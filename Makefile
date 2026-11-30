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
test: gsb/lint ## Runs all test.scm files under test/ directories, after gsb/lint
	TEST_FILES=$$(find . -type f -path '*/test/*/test.scm' -not -path '*/.*')
	if [[ -z "$${TEST_FILES}" ]]; then
		echo "No test.scm files found under test/ directories"
		exit 0
	fi
	for test_file in $${TEST_FILES}; do
		echo "TEST: $${test_file}"
		guile -L ${PWD} -s "$${test_file}"
	done

.PHONY: test/regenerate
test/regenerate: ## Regenerates markdown .html fixtures from coordinated .md files
	TEST_FILES=$$(find . -type f -path '*/test/*/test.scm' -not -path '*/.*')
	if [[ -z "$${TEST_FILES}" ]]; then
		echo "No test.scm files found under test/ directories"
		exit 0
	fi
	for test_file in $${TEST_FILES}; do
		echo "REGENERATE: $${test_file}"
		guile -L ${PWD} -s "$${test_file}" --regenerate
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

.PHONY: gsb/fetch
gsb/fetch: ## Downloads the pinned Greek Source Bible source texts into gsb/sources/
	./scripts/gsb-fetch.sh

.PHONY: gsb
gsb: ## Rebuilds the Greek Source Bible word tables (gsb/greek/) and reports from gsb/sources/
	./scripts/gsb-build.sh

.PHONY: gsb/check
gsb/check: ## Verifies the committed gsb/greek/ tables and reports match their sources
	./scripts/gsb-build.sh --check

.PHONY: gsb/swete/doctor gsb/swete/status gsb/swete/merge
gsb/swete/doctor: ## Checks the Swete transcription prerequisites
	./scripts/gsb-swete-fetch.sh doctor

gsb/swete/status: ## Shows done/missing/failing Swete leaves (BOOK=gen)
	./scripts/gsb-swete.sh status $(or $(BOOK),gen)

gsb/swete/merge: ## Rebuilds the Swete verse tables, decisions.tsv, provenance.tsv from per-leaf files
	./scripts/gsb-swete.sh merge

.PHONY: gsb/lint
gsb/lint: ## Checks the Greek Source Bible translation files (gsb/translation/) and concordance
	./scripts/gsb-check.sh

.PHONY: gsb/uses
gsb/uses: ## Lists every literal-layer use of a lemma with its sense and English (LEMMA=ἀρχή)
	@if [ -z "$(LEMMA)" ]; then echo "Usage: make gsb/uses LEMMA=<lemma as in gsb/greek/>, e.g. make gsb/uses LEMMA=ἀρχή" >&2; exit 2; fi
	./scripts/gsb-check.sh --uses "$(LEMMA)"

.PHONY: gsb/literal gsb/literal/check
gsb/literal: ## Regenerates the scripted hyper-literal English (gsb/literal/) from the Greek, form analyses, glosses and overrides
	./scripts/gsb-literal.sh generate

gsb/literal/check: ## Checks the data behind the scripted literal layer and lints its output
	./scripts/gsb-literal.sh check

# The database is built under build/ (gitignored) and published into data/:
# always gzipped, and as the plain file too while it is at most GSB_PLAIN_MAX
# bytes (90 MiB; static hosting refuses files over 100 MB).
GSB_DB := build/gsb/gsb.sqlite
GSB_DATA := wwwroot/bible/versions/gsb/data
GSB_PLAIN_MAX := 94371840
GSB_DB_INPUTS := $(wildcard gsb/books.tsv gsb/README.md gsb/schema.sql gsb/greek/*.tsv gsb/lexicon/* \
	gsb/translation/*.md gsb/translation/*/*.scm gsb/reports/*.tsv gsb/sources/*/README.md \
	gsb/sources/swete/*.tsv gsb/sources/swete/pages/*/*.txt gsb/lexicon/glosses/*.scm \
	gsb/literal/*.scm gsb/literal/*/*.scm gsb/literal/*/*.tsv) \
	scripts/gsb-db.scm scripts/gsb-db.sh scripts/lib/gsb-db.scm scripts/lib/gsb.scm scripts/lib/gsb-translation.scm \
	scripts/lib/gsb-literal.scm scripts/lib/gsb-koine.scm scripts/lib/swete.scm scripts/lib/bible.scm

.PHONY: gsb/audio gsb/audio/check
gsb/audio: $(GSB_DB) ## Makes the missing or changed word and lemma audio (assets/bible/gsb/audio/word/) from the database; needs espeak-ng and ffmpeg
	./scripts/gsb-audio.sh

gsb/audio/check: $(GSB_DB) ## Fails if a Septuagint word or lemma audio file is missing or stale, or a file is unused
	./scripts/gsb-audio.sh check

.PHONY: gsb/db
gsb/db: $(GSB_DATA)/gsb.sqlite.gz ## Builds the Greek Source Bible database from gsb/ (only when an input changed) and publishes it into wwwroot/bible/versions/gsb/data/

$(GSB_DB): $(GSB_DB_INPUTS)
	./scripts/gsb-db.sh $@

$(GSB_DATA)/gsb.sqlite.gz: $(GSB_DB)
	mkdir -p $(@D)
	gzip -6 -n -c $< > $@.tmp
	mv -f $@.tmp $@
	if [[ $$(wc -c < $<) -le $(GSB_PLAIN_MAX) ]]; then
		cp -f $< $(GSB_DATA)/gsb.sqlite
	else
		echo "GSB: $< is over $(GSB_PLAIN_MAX) bytes: publishing only $@"
		rm -f $(GSB_DATA)/gsb.sqlite
	fi

GSB_SITE_INPUTS := $(GSB_DB) $(GSB_DATA)/gsb.sqlite.gz scripts/gsb-site.scm scripts/gsb-site.sh scripts/lib/gsb-db.scm scripts/lib/gsb.scm \
	scripts/lib/md.scm scripts/lib/dirs.scm assets/bible/gsb/gsb.css assets/bible/gsb/gsb.js assets/bible/gsb/search.js assets/bible/gsb/copy.css assets/bible/gsb/copy.js \
	$(wildcard gsb/audio/words.tsv) $(wildcard templates/bible/versions/*/index.md)

.PHONY: gsb/site
gsb/site: wwwroot/bible/versions/gsb/index.html ## Renders every Greek Source Bible page from the database into wwwroot/bible/versions/gsb/

wwwroot/bible/versions/gsb/index.html: $(GSB_SITE_INPUTS)
	./scripts/gsb-site.sh
	touch $@

##@ Rendering

# The Greek Source Bible moved to openlxx.org: its old pages only redirect there.
.PHONY: gsb/redirects
gsb/redirects: ## Writes redirect pages from the old /bible/versions/gsb/ URLs to openlxx.org
	./scripts/redirect-gsb.sh

SCM_TEMPLATES := $(shell find templates/ -type f -not -path '*/.*' -name '*.html.scm')
_MD_TEMPLATES_ALL := $(shell find templates/ -type f -not -path '*/.*' -name '*.md')
MD_TEMPLATES := $(filter-out %body.md %README.md %AGENTS.md %CLAUDE.md,$(_MD_TEMPLATES_ALL))
SCM_RENDERS := $(patsubst templates/%.html.scm,wwwroot/%.html,$(SCM_TEMPLATES))
MD_RENDERS := $(patsubst templates/%.md,wwwroot/%.html,$(MD_TEMPLATES))
RENDERS := $(SCM_RENDERS) $(MD_RENDERS)

.PHONY: render
render: assets $(RENDERS) gsb/redirects ## Mirrors assets/ into wwwroot/assets/, then renders the template files into their new home

# wwwroot/assets/ is a mirror of assets/ made of hard links (rsync --link-dest):
# fast, no copied data, and files removed from assets/ are removed here too.
# Because each file IS its source file, never write into wwwroot/assets/ in
# place (cp onto an existing file, shell > redirection): that edits assets/.
# Replace files only through this target. Pages render after it.
.PHONY: assets
assets: ## Mirrors assets/ into wwwroot/assets/ as hard links (rsync --delete)
	mkdir -p wwwroot/assets
	rsync -a --delete --delete-excluded --exclude='.*' --link-dest="$(CURDIR)/assets/" assets/ wwwroot/assets/

$(RENDERS) wwwroot/bible/versions/gsb/index.html: | assets

.PHONY: clean
clean: ## Removes generated site output from wwwroot
	find wwwroot -type f -name '*.html' -delete
	rm -rf wwwroot/assets

wwwroot/%.html: templates/%.html.scm 
	echo "RENDER: $< -> $@"
	mkdir -p $$(dirname $@)
	: > $@
	guile \
		-L ${PWD} \
		-s $< >> $@

wwwroot/%.html: templates/%.md
	echo "RENDER: $< -> $@"
	mkdir -p $$(dirname $@)
	: > $@
	guile \
		-L ${PWD} \
		./scripts/render-md.scm $< >> $@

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
