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

##@ Helpers

.PHONY: help
help: ## Displays help info
	awk 'BEGIN {FS = ":.*##"; printf "\nUsage:\n  make \033[36m\033[0m\n"} /^[a-zA-Z_\/-]+:.*?##/ { printf "  \033[36m%-15s\033[0m %s\n", $$1, $$2 } /^##@/ { printf "\n\033[1m%s\033[0m\n", substr($$0, 5) } ' $(MAKEFILE_LIST)
