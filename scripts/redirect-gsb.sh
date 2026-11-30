#!/usr/bin/env bash
# Writes a redirect page at every old Greek Source Bible URL under
# /bible/versions/gsb/, sending it to the matching page on openlxx.org, where
# the GSB now lives (https://github.com/openlxx/openlxx.org).
#
# ursinia.net is static (GitHub Pages), so these are not HTTP 301s: each page
# forwards with a script, which also maps a verse or lemma anchor to its
# chapter or lemma page, and falls back to <meta http-equiv="refresh">.
set -euo pipefail

usage() {
	cat <<EOF
Usage: $0 [-h|--help] [OUT]

Writes redirect pages for the retired Greek Source Bible into OUT
(default: wwwroot/bible/versions/gsb), replacing whatever is there.
Normally run as \`make gsb/redirects\` (part of \`make render\`).
EOF
}

case "${1:-}" in
-h | --help)
	usage
	exit 0
	;;
-*)
	usage >&2
	exit 2
	;;
esac

readonly OUT="${1:-wwwroot/bible/versions/gsb}"
readonly SITE="https://openlxx.org"

# Book slugs with pages on openlxx.org (the Old Testament so far). Add a book
# here when openlxx.org publishes it.
readonly OPENLXX=(genesis exodus leviticus numbers deuteronomy joshua judges ruth
	1-samuel 2-samuel 1-kings 2-kings 1-chronicles 2-chronicles 2esd esther psalm
	proverbs ecclesiastes song-of-solomon job hosea amos micah joel obadiah jonah
	nahum habakkuk zephaniah haggai zechariah malachi isaiah jeremiah lamentations
	ezekiel daniel dan-th)
# Books the old study edition had that openlxx.org does not: sent to /study/.
readonly NOT_ON_OPENLXX=(matthew mark luke john acts romans 1-corinthians
	2-corinthians galatians ephesians philippians colossians 1-thessalonians
	2-thessalonians 1-timothy 2-timothy titus philemon hebrews james 1-peter
	2-peter 1-john 2-john 3-john jude revelation)

books_json=$(printf '"%s",' "${OPENLXX[@]}")
# go(T, K): T is the page's target; K ("read" or "study") maps a verse or
# chapter anchor (#genesis-1-1, #esther-a, #genesis-1-1-n) to the chapter page
# with the same anchor. #lemma-X goes to X's concordance page, encoded as
# openlxx.org's concordanceHref does. Anything else keeps its query and hash.
readonly SCRIPT="function go(T,K){var B=[${books_json%,}],x=location.hash,u=T+location.search+x,h='',s='';try{h=decodeURIComponent(x.slice(1))}catch(e){}
if(h.indexOf('lemma-')===0)u='${SITE}/concordance/'+h.slice(6).toLowerCase().replace(/[^\\p{L}\\p{M}()]/gu,encodeURIComponent)+'/';
else if(K){B.forEach(function(b){if((h===b||h.indexOf(b+'-')===0)&&b.length>s.length)s=b});if(s){var c=h.slice(s.length+1).split('-')[0];u='${SITE}/'+K+'/'+s+'/'+(c?c+'/':'')+x}}
location.replace(u)}"

# page PATH TARGET [KIND]: a redirect at OUT/PATH/index.html to SITE/TARGET.
page() {
	local -r dir="${OUT}/$1" target="${SITE}$2" kind="${3:-}"
	mkdir -p "$dir"
	cat >"${dir}/index.html" <<EOF
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<title>Moved to openlxx.org</title>
<link rel="canonical" href="${target}">
<script>${SCRIPT}
go('${target}','${kind}')</script>
<meta http-equiv="refresh" content="0; url=${target}">
</head>
<body>
<p>The Greek Source Bible has moved to <a href="${target}">${target}</a>.</p>
</body>
</html>
EOF
}

rm -rf "$OUT"
page "" /
page text /read/ read
page study /study/ study
page study/concordance /concordance/
page study/search /search/
page study/listen /listen/
page data /data/
# Old downloads: a directory, so the server's slash redirect lands on its page.
page data/gsb.sqlite /data/gsb.sqlite.gz
page data/gsb.sqlite.gz /data/gsb.sqlite.gz
page data/schema.sql /data/schema.sql
for slug in "${OPENLXX[@]}"; do
	page "study/${slug}" "/study/${slug}/" study
done
for slug in "${NOT_ON_OPENLXX[@]}"; do
	page "study/${slug}" /study/ study
done
echo "GSB: wrote redirects to ${SITE} into ${OUT}/"
