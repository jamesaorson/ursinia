SHELL := /usr/bin/env
.SHELLFLAGS = bash -e -c
.DEFAULT_GOAL := help
.ONESHELL:
.SILENT:

UNAME_S := $(shell uname -s)

NO_GENERATE_TEMPLATES ?= 0

##@ Development Environment

.PHONY: setup
setup: ./scripts/setup ## Setup dependencies for system
	$<

##@ Local Development

.PHONY: check
check: ## Checks formatting
	npm run check

.PHONY: test
test: ## Runs all test.clj files under test/ directories
	TEST_FILES=$$(find . -type f -path '*/test/*/test.clj' -not -path '*/.*')
	if [[ -z "$${TEST_FILES}" ]]; then
		echo "No test.clj files found under test/ directories"
		exit 0
	fi
	for test_file in $${TEST_FILES}; do
		echo "TEST: $${test_file}"
		bb "$${test_file}"
	done

.PHONY: test/regenerate
test/regenerate: ## Regenerates markdown .html fixtures from coordinated .md files
	TEST_FILES=$$(find . -type f -path '*/test/*/test.clj' -not -path '*/.*')
	if [[ -z "$${TEST_FILES}" ]]; then
		echo "No test.clj files found under test/ directories"
		exit 0
	fi
	for test_file in $${TEST_FILES}; do
		echo "REGENERATE: $${test_file}"
		bb "$${test_file}" --regenerate
	done

.PHONY: fix
fix: ## Fixes formatting issues
	npm run fix

.PHONY: format
format: ## Fixes formatting issues
	npm run fix:prettier

##@ Content Generation

.PHONY: bible
bible: ## Regenerates the amalgamated Bible markdown from the plain-text sources
	./scripts/generate-bible.sh

.PHONY: bible/check
bible/check: ## Verifies the committed Bible markdown matches its plain-text sources
	./scripts/generate-bible.sh --check

##@ Rendering

# scripts/render.clj renders every *.md page and *.html.clj template in one bb
# process, skipping pages newer than their source. FORCE=1 renders everything.
.PHONY: render
render: assets ## Mirrors assets/ into wwwroot/assets/, then renders templates/ into wwwroot/ (FORCE=1 re-renders all)
	bb scripts/render.clj $(if $(filter 1,$(FORCE)),--force)
	bb scripts/render_bible.clj $(if $(filter 1,$(FORCE)),--force)
	bb scripts/render_commentaries.clj $(if $(filter 1,$(FORCE)),--force)

# wwwroot/assets/ is a mirror of assets/ made of hard links (rsync --link-dest):
# fast, no copied data, and files removed from assets/ are removed here too.
# Because each file IS its source file, never write into wwwroot/assets/ in
# place (cp onto an existing file, shell > redirection): that edits assets/.
# Replace files only through this target. Pages render after it.
.PHONY: assets
assets: ## Mirrors assets/ into wwwroot/assets/ as hard links (rsync --delete)
	mkdir -p wwwroot/assets
	rsync -a --delete --delete-excluded --exclude='.*' --link-dest="$(CURDIR)/assets/" assets/ wwwroot/assets/

.PHONY: clean
clean: ## Removes generated site output from wwwroot
	find wwwroot -type f -name '*.html' -delete
	rm -rf wwwroot/assets
	rm -rf wwwroot/bible/commentaries/john-gill
	rm -rf wwwroot/bible/versions

.PHONY: serve
serve: ## Serve the application locally
	python3 -m http.server -d ./wwwroot --bind 127.0.0.1 8081

.PHONY: watch
watch: ## Watch for changes and re-render templates
	echo "Watching for changes in templates/ and assets/..."
	while true; do
		inotifywait -e modify,create,delete -r templates/ assets/
		$(MAKE) render || true
	done

##@ Deployment

# These targets run *on the server*, over SSH from the deploy workflow. Override
# any variable on the command line, e.g. `make deploy DEPLOY_BRANCH=staging`.
DEPLOY_BRANCH ?= main
DEPLOY_DIR ?= /srv/ursinia
DEPLOY_USER ?= $(shell id -un)
REPO_URL ?= https://github.com/jamesaorson/ursinia.git
SERVER_NAME ?= ursinia.net
# Redirects to SERVER_NAME once TLS is on.
SERVER_ALIAS ?= www.ursinia.net
SUDO ?= sudo
SITE_DIR ?= wwwroot
WEBROOT ?= /var/www/ursinia
NGINX_DIR ?= /etc/nginx
# scripts/setup owns the pinned Babashka version.
BB_VERSION = $(shell sed -n 's/^readonly BB_VERSION=//p' scripts/setup)

# Certbot runs in `certonly --webroot` mode, so it only ever writes to CERT_DIR
# and never edits the nginx config this repo owns.
ACME_WEBROOT ?= /var/www/certbot
CERT_DIR ?= /etc/letsencrypt/live/$(SERVER_NAME)
CERTBOT_EMAIL ?= jamesaorson@gmail.com
# /etc/letsencrypt/live is readable by root only, hence sudo.
HAS_CERT = $(SUDO) test -f $(CERT_DIR)/fullchain.pem

# Substitutes the @PLACEHOLDER@ tokens in the etc/nginx templates.
RENDER_CONF = sed \
	-e 's|@SERVER_NAME@|$(SERVER_NAME)|g' \
	-e 's|@SERVER_ALIAS@|$(SERVER_ALIAS)|g' \
	-e 's|@WEBROOT@|$(WEBROOT)|g' \
	-e 's|@ACME_WEBROOT@|$(ACME_WEBROOT)|g' \
	-e 's|@CERT_DIR@|$(CERT_DIR)|g'

.PHONY: deploy
deploy: deploy/pull ## Deploys on this host: sync, install bb, render, publish, reload nginx
	# Re-invoked in the deploy directory so the freshly pulled Makefile runs
	# the rest, not the copy make parsed at startup.
	$(MAKE) -C $(DEPLOY_DIR) deploy/bb
	$(MAKE) -C $(DEPLOY_DIR) deploy/release

.PHONY: deploy/pull
deploy/pull: ## Clones DEPLOY_DIR if missing, otherwise hard-resets it to origin/DEPLOY_BRANCH
	if [[ -d "$(DEPLOY_DIR)/.git" ]]; then
		git -C $(DEPLOY_DIR) fetch --prune origin $(DEPLOY_BRANCH)
		git -C $(DEPLOY_DIR) checkout --force $(DEPLOY_BRANCH)
		git -C $(DEPLOY_DIR) reset --hard origin/$(DEPLOY_BRANCH)
	else
		echo "No checkout at $(DEPLOY_DIR); cloning $(REPO_URL)"
		mkdir -p $(DEPLOY_DIR) 2>/dev/null || $(SUDO) install -d -o $(DEPLOY_USER) $(DEPLOY_DIR)
		git clone --branch $(DEPLOY_BRANCH) $(REPO_URL) $(DEPLOY_DIR)
	fi

.PHONY: deploy/bb
deploy/bb: ## Installs the pinned Babashka version if it is not the one present
	set -o pipefail
	if [[ "$$(bb --version 2>/dev/null)" != "babashka v$(BB_VERSION)" ]]; then
		curl -sSfL https://raw.githubusercontent.com/babashka/babashka/v$(BB_VERSION)/install \
			| $(SUDO) bash -s -- --version $(BB_VERSION)
	fi
	bb --version

# Starts from a clean wwwroot/ so pages whose template was deleted are not
# published again. nginx serves WEBROOT, so a failed render changes nothing live.
.PHONY: deploy/release
deploy/release: ## Checks the host, renders, publishes, and configures nginx, without syncing
	$(MAKE) deploy/doctor
	$(MAKE) clean
	$(MAKE) -j render
	$(MAKE) deploy/publish
	$(MAKE) deploy/nginx
	echo "Deployed $$(git rev-parse --short HEAD) to $(WEBROOT)"

.PHONY: deploy/publish
deploy/publish: ## Syncs the rendered site into WEBROOT
	if [[ ! -s "$(SITE_DIR)/index.html" ]]; then
		echo "Error: $(SITE_DIR)/index.html is missing; refusing to publish. Run 'make render' first."
		exit 1
	fi
	$(SUDO) install -d -m 0755 $(WEBROOT)
	$(SUDO) rsync -a --delete --delay-updates --chmod=Du=rwx,Dgo=rx,Fu=rw,Fgo=r $(SITE_DIR)/ $(WEBROOT)/

.PHONY: deploy/nginx
deploy/nginx: ## Installs the nginx site (HTTPS once a certificate exists) and reloads nginx
	site=$(NGINX_DIR)/sites-available/ursinia.conf
	enabled=$(NGINX_DIR)/sites-enabled/ursinia.conf
	snippet=$(NGINX_DIR)/snippets/ursinia-static.conf
	work="$$(mktemp -d)"
	trap 'rm -rf "$$work"' EXIT
	# nginx -t fails on a missing ssl_certificate, so serve HTTPS only once the
	# certificate exists.
	if $(HAS_CERT); then
		source=etc/nginx/ursinia-tls.conf
		echo "nginx: HTTPS ($(CERT_DIR))"
	else
		source=etc/nginx/ursinia.conf
		echo "nginx: HTTP only; run 'make deploy/tls' to issue a certificate"
	fi
	$(RENDER_CONF) "$$source" > "$$work/site"
	$(RENDER_CONF) etc/nginx/snippets/ursinia-static.conf > "$$work/snippet"
	if [[ -f "$$site" ]]; then cp "$$site" "$$work/site.bak"; fi
	if [[ -f "$$snippet" ]]; then cp "$$snippet" "$$work/snippet.bak"; fi
	$(SUDO) install -d -m 0755 $(ACME_WEBROOT) \
		$(NGINX_DIR)/sites-available $(NGINX_DIR)/sites-enabled $(NGINX_DIR)/snippets
	$(SUDO) install -m 0644 "$$work/site" "$$site"
	$(SUDO) install -m 0644 "$$work/snippet" "$$snippet"
	$(SUDO) ln -sfn "$$site" "$$enabled"
	# A rejected config must not stay behind, or the next unrelated reload
	# takes the site down.
	if ! $(SUDO) nginx -t; then
		echo "Error: nginx rejected the config above; restoring the previous one."
		if [[ -f "$$work/site.bak" ]]; then
			$(SUDO) install -m 0644 "$$work/site.bak" "$$site"
		else
			$(SUDO) rm -f "$$site" "$$enabled"
		fi
		if [[ -f "$$work/snippet.bak" ]]; then
			$(SUDO) install -m 0644 "$$work/snippet.bak" "$$snippet"
		else
			$(SUDO) rm -f "$$snippet"
		fi
		exit 1
	fi
	$(SUDO) systemctl reload nginx

.PHONY: deploy/tls
deploy/tls: ## Issues the Let's Encrypt certificate, then switches nginx to HTTPS
	if ! command -v certbot >/dev/null 2>&1; then
		echo "Error: certbot is not installed. Run: $(SUDO) apt-get install -y certbot"
		exit 1
	fi
	# The site must already serve ACME_WEBROOT for the challenge.
	$(MAKE) deploy/nginx
	$(SUDO) certbot certonly --webroot \
		--webroot-path $(ACME_WEBROOT) \
		--cert-name $(SERVER_NAME) \
		--domain $(SERVER_NAME) --domain $(SERVER_ALIAS) \
		--email $(CERTBOT_EMAIL) \
		--agree-tos --no-eff-email --non-interactive \
		--keep-until-expiring --expand \
		--deploy-hook 'systemctl reload nginx'
	$(MAKE) deploy/nginx

.PHONY: deploy/doctor
deploy/doctor: ## Checks that this host can be deployed to
	failed=0
	check() {
		if eval "$$2" >/dev/null 2>&1; then
			echo "  ok    $$1"
		else
			echo "  FAIL  $$1 -> $$3"
			failed=1
		fi
	}
	check "git" "command -v git" "sudo apt-get install -y git"
	check "bb $(BB_VERSION)" "[[ \"\$$(bb --version)\" == 'babashka v$(BB_VERSION)' ]]" "run 'make deploy/bb'"
	check "rsync" "command -v rsync" "sudo apt-get install -y rsync"
	check "nginx" "command -v nginx || [[ -x /usr/sbin/nginx ]]" "sudo apt-get install -y nginx"
	check "passwordless sudo" "$(SUDO) -n true" "grant $(DEPLOY_USER) NOPASSWD sudo so deploys can run unattended"
	for template in ursinia.conf ursinia-tls.conf snippets/ursinia-static.conf; do
		check "etc/nginx/$$template" "[[ -f etc/nginx/$$template ]]" "run make from the repo root"
	done
	if $(HAS_CERT) 2>/dev/null; then
		echo "  ok    TLS certificate for $(SERVER_NAME)"
	else
		echo "  note  no certificate for $(SERVER_NAME); serving HTTP only (see 'make deploy/tls')"
	fi
	if [[ "$$failed" -ne 0 ]]; then
		echo "Deploy prerequisites are missing; fix the FAIL lines above."
		exit 1
	fi

##@ Helpers

.PHONY: help
help: ## Displays help info
	awk 'BEGIN {FS = ":.*##"; printf "\nUsage:\n  make \033[36m\033[0m\n"} /^[a-zA-Z_\/-]+:.*?##/ { printf "  \033[36m%-15s\033[0m %s\n", $$1, $$2 } /^##@/ { printf "\n\033[1m%s\033[0m\n", substr($$0, 5) } ' $(MAKEFILE_LIST)
