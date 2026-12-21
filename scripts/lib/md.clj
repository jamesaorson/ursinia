;; Copyright (C) 2026
;;
;; Markdown to HTML. The document is parsed into Hiccup: elements are vectors
;; ([:p {:id "x"} "text"]), groups of sibling nodes are seqs (Hiccup rejects a
;; vector that does not start with a tag). Parsing leaves a few marker elements
;; ([:footnote-ref ...], [:footnote-def ...], [:link-ref ...], [:link-def ...])
;; that later passes resolve.

(ns scripts.lib.md
  (:require [clojure.string :as str]
            [clojure.walk :as walk]
            [hiccup2.core :as h]
            [scripts.lib.bible :as bible]
            [scripts.lib.html :as html]
            [scripts.lib.text :as text]))

(def text->id text/text->id)

(defn- index-of
  "Index of the literal NEEDLE in S at or after FROM, or nil."
  ([^String s ^String needle] (index-of s needle 0))
  ([^String s ^String needle from]
   (let [i (.indexOf s needle (int from))] (when-not (neg? i) i))))

(defn- starts-with-at? [^String s i ^String prefix]
  (.startsWith s prefix (int i)))

(defn- char-at [^String s i] (.charAt s (int i)))

(defn- blank-line? [s]
  (= "" (text/trim s)))

(defn- element? [x]
  (and (vector? x) (keyword? (first x))))

(defn- read-lines
  "Read all of IN (anything slurp accepts) into lines that keep their trailing
newline, as Guile's (read-line port 'concat) does."
  [in]
  (vec (re-seq #"[^\n]*\n|[^\n]+" (slurp in))))

(defn- parse-frontmatter-line
  "Parse a single 'key: value' YAML line into a [key value] pair, or nil."
  [line]
  (let [colon-pos (index-of line ":")]
    (when (and colon-pos (pos? colon-pos))
      (let [key (text/trim-right (subs line 0 colon-pos))
            raw (text/trim-left (subs line (inc colon-pos)))
            len (count raw)
            ;; Strip surrounding YAML double-quotes if present
            val (if (and (>= len 2)
                         (= \" (char-at raw 0))
                         (= \" (char-at raw (dec len))))
                  (subs raw 1 (dec len))
                  raw)]
        [(keyword key) val]))))

(defn parse-frontmatter
  "Parse lines that may begin with YAML frontmatter delimited by ---.
Returns a map of keyword keys to string values (the first occurrence of a key
wins), or {} if no frontmatter is present."
  [lines]
  (if (and (seq lines) (= "---" (text/trim-right (first lines))))
    (reduce (fn [fm line]
              (let [[k v :as pair] (parse-frontmatter-line (text/trim-right line))]
                (if (and pair (not (contains? fm k))) (assoc fm k v) fm)))
            {}
            (take-while #(not= "---" (text/trim-right %)) (rest lines)))
    {}))

(defn read-frontmatter
  "Read IN (anything slurp accepts: a path, file or reader) and return its
parsed frontmatter as a map."
  [in]
  (parse-frontmatter (read-lines in)))

(defn- drop-frontmatter [lines]
  (if (and (seq lines) (= "---" (text/trim-right (first lines))))
    (rest (drop-while #(not= "---" (text/trim-right %)) (rest lines)))
    lines))

(declare heading-line->node)

(def ^:private word-count-token "{{word-count}}")

(defn- expand-word-count
  "Replace {{word-count}} with the number of words on the lines below it. Headings
and bare punctuation (list markers, dashes) are not counted."
  [lines]
  (let [[above [line & below]] (split-with #(not (str/includes? % word-count-token)) lines)]
    (if-not line
      lines
      (let [n (->> below
                   (remove heading-line->node)
                   (mapcat #(re-seq #"\S+" %))
                   (filter #(re-find #"[\p{L}\p{N}]" %))
                   count)]
        (concat above [(str/replace line word-count-token (str n))] below)))))

;; Backslash escapes. Every matcher below looks for literal delimiters, so an
;; escaped character is swapped for a stand-in none of them recognize, and
;; swapped back once the text is parsed. The stand-ins are the 32 Unicode
;; noncharacters U+FDD0..U+FDEF (reserved for internal use, never valid in a
;; document), one per ASCII punctuation character.
(def ^:private escapable "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~")
(def ^:private stand-in-base 0xFDD0)

;; A code span, else a run of backticks that opens none, else an escape. Spans
;; and runs are matched only to step over them: a backslash in code is literal.
(def ^:private escape-re
  #"(`++)(?s:.*?)(?<!`)\1(?!`)|`++|\\(\p{Punct})")

(defn- protect-escapes
  "Replace each backslash escape in TEXT with its stand-in. Idempotent."
  [text]
  (str/replace text escape-re
               (fn [[match _ escaped]]
                 (if escaped
                   (str (char (+ stand-in-base (index-of escapable escaped))))
                   match))))

(defn- restore-escapes
  "Replace each stand-in in TEXT with the character that was escaped."
  [text]
  (str/replace text #"[\uFDD0-\uFDEF]"
               #(str (char-at escapable (- (int (char-at % 0)) stand-in-base)))))

(declare parse-inline split-trailing-anchor)

(defn- parse-inline-text
  "Parse a whole block's inline TEXT, honoring backslash escapes. The matchers
recurse through parse-inline instead, on text that is already protected."
  [text]
  (walk/postwalk #(if (string? %) (restore-escapes %) %)
                 (parse-inline (protect-escapes text))))

(defn- heading-line->node [line]
  (let [i (count (re-find #"^#*" line))]
    (when (and (> i 0)
               (<= i 6)
               (< i (count line))
               (= \space (char-at line i)))
      (let [raw (text/trim (subs line (inc i)))
            tag (keyword (str "h" i))
            [body id] (split-trailing-anchor raw)]
        (if id
          (into [tag {:id id}] (parse-inline-text body))
          (into [tag] (parse-inline-text body)))))))

;; A run of N backticks closed by the next run of exactly N.
(def ^:private code-span-re #"(?<!`)(`+)(?!`)(.+?)(?<!`)\1(?!`)")

(defn- parse-inline-code-at
  "Match a code span at I. Its content is literal, so it is never parsed further.
One space of padding is dropped from each side, so a span can hold backticks."
  [^String text i]
  (when (starts-with-at? text i "`")
    (let [m (doto (re-matcher code-span-re text)
              (.useTransparentBounds true)
              (.region (int i) (count text)))]
      (when (.lookingAt m)
        (let [content (.group m 2)]
          [(.end m) [:code (or (second (re-matches #" (.*\S.*) " content)) content)]])))))

(defn- index-of-outside-code
  "Like index-of, but ignores a NEEDLE inside a code span."
  [text needle from]
  (loop [from from]
    (when-let [end (index-of text needle from)]
      (let [tick (index-of text "`" from)]
        (if (and tick (< tick end))
          (recur (or (first (parse-inline-code-at text tick)) (inc tick)))
          end)))))

(defn- parse-inline-link-at [text i]
  (when (starts-with-at? text i "[")
    (let [len (count text)
          label-end (index-of-outside-code text "]" (inc i))]
      (when (and label-end
                 (< (+ label-end 2) len)
                 (= \( (char-at text (inc label-end))))
        (when-let [href-end (index-of text ")" (+ label-end 2))]
          [(inc href-end)
           (into [:a {:href (subs text (+ label-end 2) href-end)}]
                 (parse-inline (subs text (inc i) label-end)))])))))

;; A [^label] footnote label: no whitespace and no brackets.
(def ^:private footnote-label-re
  (re-pattern (str "[^" text/whitespace-chars "\\[\\]]*")))

(defn- parse-inline-footnote-at
  "Match a [^label] footnote reference at I.
Emits a [:footnote-ref label] marker; numbering happens later, in document order."
  [text i]
  (when (starts-with-at? text i "[^")
    (let [label-end (index-of text "]" (+ i 2))]
      (when (and label-end
                 (not= label-end (+ i 2))
                 (re-matches footnote-label-re (subs text (+ i 2) label-end)))
        [(inc label-end) [:footnote-ref (subs text (+ i 2) label-end)]]))))

(defn- parse-inline-reference-link-at
  "Match a reference link: [label][key], [label][] or the shortcut [label].
Emits a [:link-ref key suffix label ...] marker, SUFFIX being the source text after
the label; the definition map is applied later.
Runs after the inline [label](href) form, so that always wins."
  [text i]
  (when (and (starts-with-at? text i "[")
             (not (starts-with-at? text i "[^")))
    (let [label-end (index-of-outside-code text "]" (inc i))]
      (when (and label-end (> label-end (inc i)))
        (let [label (subs text (inc i) label-end)
              bracketed? (and (< (inc label-end) (count text))
                              (= \[ (char-at text (inc label-end))))
              key-end (when bracketed? (index-of text "]" (+ label-end 2)))]
          (cond
            (and bracketed? key-end)
            (let [key (subs text (+ label-end 2) key-end)]
              [(inc key-end)
               (into [:link-ref (text/downcase (if (= "" key) label key))
                      (subs text label-end (inc key-end))]
                     (parse-inline label))])

            bracketed? nil

            :else
            [(inc label-end)
             (into [:link-ref (text/downcase label) "]"]
                   (parse-inline label))]))))))

(defn- parse-inline-image-at [text i]
  (when (starts-with-at? text i "![")
    (let [len (count text)
          label-end (index-of text "]" (+ i 2))]
      (when (and label-end
                 (< (+ label-end 2) len)
                 (= \( (char-at text (inc label-end))))
        (when-let [href-end (index-of text ")" (+ label-end 2))]
          [(inc href-end)
           [:img {:src (subs text (+ label-end 2) href-end)
                  :alt (subs text (+ i 2) label-end)}]])))))

(defn- parse-inline-delimited-at [text i delimiter tag]
  (let [delim-len (count delimiter)]
    (when (starts-with-at? text i delimiter)
      (let [end (index-of-outside-code text delimiter (+ i delim-len))]
        (when (and end (not= end (+ i delim-len)))
          [(+ end delim-len)
           (into [tag] (parse-inline (subs text (+ i delim-len) end)))])))))

;; Every inline construct starts with one of these characters, so the scan can
;; jump straight to the next one instead of trying each matcher at every index.
(def ^:private inline-start-re #"[\[!*_`]")

(defn- parse-inline [^String text]
  (let [len (count text)
        m (re-matcher inline-start-re text)
        flush-text (fn [nodes start end]
                     (if (= start end) nodes (conj nodes (subs text start end))))]
    (loop [i 0 plain-start 0 nodes []]
      (if (or (>= i len) (not (.find m (int i))))
        (seq (flush-text nodes plain-start len))
        (let [c (.start m)]
          (if-let [[next-i node] (or (parse-inline-code-at text c)
                                     (parse-inline-image-at text c)
                                     (parse-inline-footnote-at text c)
                                     (parse-inline-link-at text c)
                                     (parse-inline-reference-link-at text c)
                                     (parse-inline-delimited-at text c "**" :strong)
                                     (parse-inline-delimited-at text c "__" :strong)
                                     (parse-inline-delimited-at text c "*" :em)
                                     (parse-inline-delimited-at text c "_" :em))]
            (recur next-i next-i (conj (flush-text nodes plain-start c) node))
            (recur (inc c) plain-start nodes)))))))

(defn- line-indent
  "Count leading spaces in LINE."
  [line]
  (count (re-find #"^ *" line)))

(defn- list-marker-at
  "If LINE has a list marker at column INDENT, return [type item-text], else nil."
  [line indent]
  (let [len (count line)]
    (when (>= len (+ indent 2))
      (if (and (#{\- \* \+} (char-at line indent))
               (= \space (char-at line (inc indent))))
        [:ul (text/trim (subs line (+ indent 2)))]
        (loop [i indent]
          (cond
            (>= i len) nil
            (Character/isDigit (char-at line i)) (recur (inc i))
            (and (> i indent)
                 (= \. (char-at line i))
                 (< (inc i) len)
                 (= \space (char-at line (inc i))))
            [:ol (text/trim (subs line (+ i 2)))]
            :else nil))))))

(defn- thematic-break?
  "True if LINE is only three or more of the same -, * or _, optionally spaced."
  [line]
  (boolean (re-matches #"([-*_])(?:[ \t]*\1){2,}\s*" line)))

(defn- blockquote-line?
  "True if LINE starts with a > marker, optionally indented."
  [line]
  (str/starts-with? (text/trim line) ">"))

(defn- collect-list-block
  "Consume lines belonging to a list starting at BASE-INDENT (no blank lines, indent >= base).
An unindented thematic break or blockquote ends the list.
Returns [collected-lines remaining-lines]."
  [lines base-indent]
  (loop [rest-lines lines acc []]
    (if-let [[line & more] (seq rest-lines)]
      (if (or (blank-line? line)
              (thematic-break? line)
              (str/starts-with? line ">")
              (< (line-indent line) base-indent))
        [acc rest-lines]
        (recur more (conj acc line)))
      [acc nil])))

(defn- parse-list-block
  "Recursively parse a list block at BASE-INDENT. Returns a [:ul/:ol [:li ...] ...] or nil."
  [lines base-indent]
  (let [build-item (fn [cur-text sub-acc]
                     (when cur-text
                       (let [[text id] (split-trailing-anchor cur-text)
                             sub-node (when (seq sub-acc)
                                        (parse-list-block sub-acc (apply min (map line-indent sub-acc))))
                             body (cond-> (vec (parse-inline-text text)) sub-node (conj sub-node))]
                         (if id
                           (into [:li {:id id}] body)
                           (into [:li] body)))))]
    (loop [rest-lines (seq lines) list-type nil items [] cur-text nil sub-acc []]
      (if-let [[line & more] rest-lines]
        (let [indent (line-indent line)
              marker (list-marker-at line base-indent)]
          (cond
            marker
            (let [item (build-item cur-text sub-acc)]
              (recur more (or list-type (first marker)) (cond-> items item (conj item))
                     (second marker) []))

            (> indent base-indent)
            ;; Route to sub-acc if: line has a list marker at its indent (sub-item),
            ;; or we're already collecting sub-items (continuation of a sub-item).
            ;; Otherwise it's a continuation of the current item's text.
            (if (or (list-marker-at line indent) (seq sub-acc))
              (recur more list-type items cur-text (conj sub-acc line))
              (recur more list-type items
                     (if cur-text
                       (str cur-text " " (text/trim line))
                       (text/trim line))
                     sub-acc))

            :else
            (recur more list-type items cur-text sub-acc)))
        (let [item (build-item cur-text sub-acc)
              all (cond-> items item (conj item))]
          (when (and list-type (seq all))
            (into [list-type] all)))))))

;; A {#id} anchor id: no whitespace and no braces.
(def ^:private anchor-id-re
  (re-pattern (str "[^" text/whitespace-chars "{}]*")))

(defn- split-trailing-anchor
  "Split a trailing {#id} anchor marker off the end of TEXT.
Returns [text-without-marker id], with trailing space trimmed from the text.
If TEXT does not end in a well-formed marker, returns [TEXT nil], so ordinary
content containing braces is left alone. The returned text has its backslash
escapes protected, so an escaped brace cannot form a marker."
  [raw]
  (let [^String text (protect-escapes raw)
        len (count text)]
    (if (or (zero? len) (not= \} (char-at text (dec len))))
      [text nil]
      (let [open (.lastIndexOf text "{")]
        (if (or (neg? open)
                (not (starts-with-at? text open "{#"))
                (>= (+ open 2) (dec len)))
          [text nil]
          (let [id (subs text (+ open 2) (dec len))]
            (if (re-matches anchor-id-re id)
              [(text/trim-right (subs text 0 open)) id]
              [text nil])))))))

(defn- footnote-definition-at
  "Parse a \"[^label]: text\" definition line into [label text], or nil."
  [line]
  (when (str/starts-with? line "[^")
    (let [label-end (index-of line "]" 2)]
      (when (and label-end
                 (> label-end 2)
                 (< (inc label-end) (count line))
                 (= \: (char-at line (inc label-end)))
                 (re-matches footnote-label-re (subs line 2 label-end)))
        [(restore-escapes (protect-escapes (subs line 2 label-end)))
         (text/trim-left (subs line (+ label-end 2)))]))))

(defn- unescape-table-pipes
  "Trim CELL and turn its escaped pipes back into literal ones."
  [cell]
  (str/replace (text/trim cell) "\\|" "|"))

(defn- split-table-row
  "Split a pipe-table row into trimmed cell strings.
A leading and trailing pipe are optional; \"\\|\" is a literal pipe in a cell."
  [line]
  (let [trimmed (text/trim line)
        a (if (str/starts-with? trimmed "|") (subs trimmed 1) trimmed)
        inner (if (str/ends-with? a "|") (subs a 0 (dec (count a))) a)]
    ;; A pipe is a separator unless a backslash precedes it.
    (mapv unescape-table-pipes (str/split inner #"(?<!\\)\|" -1))))

(defn- table-alignment
  "Read one delimiter cell (\"---\", \":--\", \":-:\", \"--:\") into an alignment, or nil."
  [cell]
  (let [left? (str/starts-with? cell ":")
        right? (str/ends-with? cell ":")
        dashes (str/replace cell #"\A:+|:+\z" "")]
    (when (re-matches #"-+" dashes)
      (cond (and left? right?) "center"
            right? "right"
            left? "left"
            :else "none"))))

(defn- table-delimiter-row
  "Return the column alignments for a delimiter row, or nil."
  [line]
  (when (index-of line "|")
    (let [alignments (mapv table-alignment (split-table-row line))]
      (when (and (seq alignments) (every? some? alignments))
        alignments))))

(defn- table-start?
  "True if LINE is a table header row and NEXT-LINE its delimiter row."
  [line next-line]
  (when (index-of line "|")
    (when-let [alignments (table-delimiter-row next-line)]
      (= (count alignments) (count (split-table-row line))))))

(defn- table-cell [tag alignment content]
  (if (= "none" alignment)
    (into [tag] content)
    (into [tag {:style (str "text-align: " alignment)}] content)))

(defn- table-row
  "Build a [:tr ...] from LINE, padded or truncated to the header's column count."
  [tag alignments line]
  (let [cells (split-table-row line)
        width (count alignments)
        sized (take width (concat cells (repeat "")))]
    (into [:tr] (map (fn [alignment cell] (table-cell tag alignment (parse-inline-text cell)))
                     alignments
                     sized))))

(defn- collect-table-rows
  "Consume body rows of a table: contiguous non-blank lines containing a pipe."
  [lines]
  (loop [rest-lines (seq lines) acc []]
    (if-let [[line & more] rest-lines]
      (if (or (blank-line? line) (not (index-of line "|")))
        [acc rest-lines]
        (recur more (conj acc line)))
      [acc nil])))

(defn- parse-table-block
  "Build a table node. LINES starts at the delimiter row.
Returns [node remaining-lines]."
  [header-line lines]
  (let [alignments (table-delimiter-row (first lines))
        [body-lines remaining] (collect-table-rows (rest lines))]
    [;; Wrapped so a wide table scrolls inside its own box instead of
     ;; widening the page on a narrow viewport.
     [:div {:class "table-scroll"}
      (cond-> [:table [:thead (table-row :th alignments header-line)]]
        (seq body-lines)
        (conj (into [:tbody] (map #(table-row :td alignments %)) body-lines)))]
     remaining]))

(defn- link-definition-at
  "Parse a \"[key]: url\" or \"[key]: url \\\"title\\\"\" definition into [key url title], or nil.
A footnote definition ([^label]: ...) is not one of these."
  [raw]
  (when (and (str/starts-with? raw "[")
             (not (str/starts-with? raw "[^")))
    (let [line (protect-escapes raw)
          key-end (index-of line "]" 1)]
      (when (and key-end
                 (> key-end 1)
                 (< (inc key-end) (count line))
                 (= \: (char-at line (inc key-end))))
        (let [rest-text (text/trim-left (subs line (+ key-end 2)))
              quote-start (index-of rest-text "\"")
              url-part (text/trim-right (if quote-start (subs rest-text 0 quote-start) rest-text))
              title (when quote-start
                      (when-let [close (index-of rest-text "\"" (inc quote-start))]
                        (subs rest-text (inc quote-start) close)))
              ;; An <angle-bracketed> url is allowed by CommonMark.
              url (if (and (str/starts-with? url-part "<") (str/ends-with? url-part ">"))
                    (subs url-part 1 (dec (count url-part)))
                    url-part)]
          (when-not (= "" url)
            (mapv #(some-> % restore-escapes)
                  [(text/downcase (subs line 1 key-end)) url title])))))))

(defn- collect-footnote-continuation
  "Consume the continuation lines of a footnote definition.
Stops at a blank line or at the next definition, so definitions written on
consecutive lines stay separate. Returns [collected-lines remaining-lines]."
  [lines]
  (loop [rest-lines (seq lines) acc []]
    (if-let [[line & more] rest-lines]
      (if (or (blank-line? line) (footnote-definition-at (text/trim line)))
        [acc rest-lines]
        (recur more (conj acc (text/trim line))))
      [acc nil])))

(defn- paragraph->node
  "Build a [:p ...] node from paragraph TEXT, honoring a trailing {#id} anchor."
  [text]
  (let [[body id] (split-trailing-anchor text)]
    (if id
      (into [:p {:id id}] (parse-inline-text body))
      (into [:p] (parse-inline-text body)))))

(declare parse-markdown)

(defn- parse-blockquote
  "Parse consecutive > LINES into a seq of blocks: the [:blockquote ...] itself,
then any link or footnote definitions written inside it, which the later passes
only look for at the top level."
  [lines]
  (let [definition? (comp #{:link-def :footnote-def} first)
        blocks (parse-markdown (map #(str/replace-first % #"^\s*> ?" "") lines))]
    (cons (into [:blockquote] (remove definition?) blocks)
          (filter definition? blocks))))

(defn- parse-markdown [lines]
  (let [flush-paragraph (fn [blocks paragraph-lines]
                          (if (seq paragraph-lines)
                            (conj blocks (paragraph->node (str/join " " paragraph-lines)))
                            blocks))
        flush-code (fn [blocks code-lines]
                     (if (seq code-lines)
                       (conj blocks [:pre [:code (str/join "\n" code-lines)]])
                       blocks))]
    (loop [rest-lines (seq lines) blocks [] paragraph-lines [] in-code? false code-lines []]
      (if-let [[line & more] rest-lines]
        (let [trimmed (text/trim line)
              fence? (str/starts-with? trimmed "```")]
          (cond
            in-code?
            (if fence?
              (recur more (flush-code blocks code-lines) paragraph-lines false [])
              (recur more blocks paragraph-lines true (conj code-lines line)))

            fence?
            (recur more (flush-paragraph blocks paragraph-lines) [] true [])

            (= "" trimmed)
            (recur more (flush-paragraph blocks paragraph-lines) [] false code-lines)

            (thematic-break? trimmed)
            (recur more (conj (flush-paragraph blocks paragraph-lines) [:hr]) [] false code-lines)

            (blockquote-line? line)
            (let [[quoted remaining] (split-with blockquote-line? rest-lines)]
              (recur (seq remaining)
                     (into (flush-paragraph blocks paragraph-lines) (parse-blockquote quoted))
                     [] false code-lines))

            :else
            (if-let [heading (heading-line->node trimmed)]
              (recur more (conj (flush-paragraph blocks paragraph-lines) heading) [] false code-lines)
              (if-let [link-def (link-definition-at trimmed)]
                (recur more (conj (flush-paragraph blocks paragraph-lines) (into [:link-def] link-def))
                       [] false code-lines)
                (if-let [[label def-text] (footnote-definition-at trimmed)]
                  (let [[extra remaining] (collect-footnote-continuation more)]
                    (recur remaining
                           (conj (flush-paragraph blocks paragraph-lines)
                                 (into [:footnote-def label]
                                       (parse-inline-text (str/join " " (cons def-text extra)))))
                           [] false code-lines))
                  (cond
                    (and more (table-start? line (first more)))
                    (let [[node remaining] (parse-table-block line more)]
                      (recur remaining (conj (flush-paragraph blocks paragraph-lines) node)
                             [] false code-lines))

                    (list-marker-at line 0)
                    (let [[list-lines remaining] (collect-list-block rest-lines 0)
                          node (parse-list-block list-lines 0)]
                      (recur remaining
                             (cond-> (flush-paragraph blocks paragraph-lines) node (conj node))
                             [] false code-lines))

                    :else
                    (recur more blocks (conj paragraph-lines trimmed) false code-lines)))))))
        (flush-code (flush-paragraph blocks paragraph-lines) code-lines)))))

;;; ---------------------------------------------------------------------------
;;; Footnotes
;;;
;;; Parsing leaves [:footnote-ref label] markers in the tree and [:footnote-def
;;; label ...] blocks wherever the definitions were written. This pass numbers
;;; the references in document order, pulls the definitions out of the flow, and
;;; appends them as an ordered list with back-links.
;;; ---------------------------------------------------------------------------

(defn- tagged? [tag node]
  (and (vector? node) (= tag (first node))))

(defn- footnote-ref-labels
  "List every footnote label referenced in NODE, in document order, with repeats."
  [node]
  (cond
    (and (tagged? :footnote-ref node) (= 2 (count node))) [(second node)]
    (string? node) []
    (element? node) (mapcat footnote-ref-labels (rest node))
    (sequential? node) (mapcat footnote-ref-labels node)
    :else []))

(defn- number-footnotes
  "Assign numbers in first-reference order, then to any unreferenced DEFINED
label. Only defined labels are numbered, so a reference with no definition has
nothing to point at and is left literal. Returns a map of label to number."
  [labels defined]
  (let [defined-set (set defined)]
    (reduce (fn [numbers label]
              (if (contains? numbers label)
                numbers
                (assoc numbers label (inc (count numbers)))))
            {}
            (concat (filter defined-set labels) defined))))

(defn- footnote-ref-node
  "Superscript link to a footnote. Only the first reference carries the id the
back-link targets, since duplicate ids would be invalid."
  [number first?]
  [:sup (if first?
          {:id (str "fnref-" number) :class "footnote-ref"}
          {:class "footnote-ref"})
   [:a {:href (str "#fn-" number)} (str number)]])

(defn- resolve-footnote-refs
  "Replace [:footnote-ref label] markers with numbered superscript links.
A reference with no definition stays literal, so nothing is silently dropped.
SEEN (a volatile set) spans the whole document -- it must not be per-node, or
every block would restart it and re-emit an id that is meant to appear exactly
once. The walk is eager and left-to-right so \"first reference\" means
document order."
  [numbers seen node]
  (let [walk #(resolve-footnote-refs numbers seen %)]
    (cond
      (and (tagged? :footnote-ref node) (= 2 (count node)))
      (let [label (second node)]
        (if-let [number (numbers label)]
          (let [first? (not (contains? @seen label))]
            (vswap! seen conj label)
            (footnote-ref-node number first?))
          (str "[^" label "]")))
      (string? node) node
      (element? node) (into [(first node)] (map walk) (rest node))
      (sequential? node) (seq (mapv walk node))
      :else node)))

(defn- footnote-list-node
  "Build the ordered list of footnote definitions, sorted by assigned number."
  [numbers defs]
  (let [entries (keep (fn [[_ label & content]]
                        (when-let [number (numbers label)] [number content]))
                      defs)]
    (into [:ol {:class "footnotes"}]
          (map (fn [[number content]]
                 (-> [:li {:id (str "fn-" number)}]
                     (into content)
                     (conj " " [:a {:href (str "#fnref-" number) :class "footnote-backref"}
                                "\u21a9"]))))
          (sort-by first entries))))

(defn- resolve-footnotes
  "Number footnote references, move definitions to the end, and link the two."
  [nodes]
  (let [defs (filter #(tagged? :footnote-def %) nodes)]
    (if (empty? defs)
      nodes
      (let [body (remove #(tagged? :footnote-def %) nodes)
            numbers (number-footnotes (mapcat footnote-ref-labels body) (map second defs))
            seen (volatile! #{})
            resolved (mapv #(resolve-footnote-refs numbers seen %) body)]
        (conj resolved (footnote-list-node numbers defs))))))

(defn- resolve-link-refs
  "Replace [:link-ref key suffix label ...] markers using DEFINITIONS.
An unresolved key keeps its brackets around the parsed label, so ordinary prose that
happens to use brackets -- \"**[CLAIM]**\" and the like -- is left alone."
  [definitions node]
  (cond
    (and (tagged? :link-ref node) (>= (count node) 3))
    (let [[_ key suffix & raw-label] node
          label (map #(resolve-link-refs definitions %) raw-label)]
      (if-let [[url title] (definitions key)]
        (into [:a (if title {:href url :title title} {:href url})] label)
        (concat ["["] label [suffix])))
    (string? node) node
    (element? node) (into [(first node)] (map #(resolve-link-refs definitions %)) (rest node))
    (sequential? node) (seq (mapv #(resolve-link-refs definitions %) node))
    :else node))

(defn- resolve-reference-links
  "Apply [key]: url definitions to the reference-link markers left by parsing."
  [nodes]
  (let [definitions (reduce (fn [defs [_ key url title]]
                              (if (contains? defs key) defs (assoc defs key [url title])))
                            {}
                            (filter #(tagged? :link-def %) nodes))]
    (mapv #(resolve-link-refs definitions %)
          (remove #(tagged? :link-def %) nodes))))

(defn- text-from-hiccup
  "Extract all text content from a node, recursively. Like the SXML original,
attribute values count as text (an SXML attribute list was just another node)."
  [node]
  (cond
    (string? node) node
    (element? node) (apply str (map (fn [child]
                                      (if (map? child)
                                        (apply str (filter string? (vals child)))
                                        (text-from-hiccup child)))
                                    (rest node)))
    ;; An SXML node list skipped its head, as it would a tag.
    (sequential? node) (apply str (map text-from-hiccup (rest node)))
    :else ""))

;;; ---------------------------------------------------------------------------
;;; Scripture reference linking
;;;
;;; Turns bare references in prose ("Exodus 6:7", "Genesis 1:1-3") into links to
;;; the full-text Bible pages. This runs over the parsed tree rather than the
;;; raw markdown, so existing links, code spans and fenced blocks are already
;;; separate nodes and are left alone for free.
;;; ---------------------------------------------------------------------------

(def ^:private scripture-base-url "/bible/versions/bsb/text/")

(def ^:private scripture-book-aliases
  ;; Spellings that appear in prose but are not the canonical display name.
  [["Psalms" "Psalm"]
   ["Song of Songs" "Song of Solomon"]])

(def ^:private scripture-books
  ;; [name slug], longest name first so "1 John" wins over "John" and
  ;; "Song of Solomon" is never truncated to "Song".
  (sort-by #(- (count (first %)))
           (concat
            (map (fn [book] [(bible/book-display-name book) (bible/book-slug book)])
                 bible/bible-books)
            (keep (fn [[alias canonical]]
                    (when-let [book (bible/book-by-display-name canonical)]
                      [alias (bible/book-slug book)]))
                  scripture-book-aliases))))

(defn- word-char? [c]
  (or (Character/isLetter (char c)) (Character/isDigit (char c))))

(defn- range-separator? [c]
  (or (= c \-) (= c \u2013)))

(defn- scan-digits
  "Return [n end]: the integer of the digit run at I (or nil) and its end."
  [text i]
  (let [len (count text)
        j (loop [j i]
            (if (and (< j len) (Character/isDigit (char-at text j)))
              (recur (inc j))
              j))]
    (if (= j i)
      [nil i]
      [(parse-long (subs text i j)) j])))

(defn- match-name-at
  "Return [value end] for the first [name value] entry named at I, or nil.
A name only matches as a whole word."
  [entries text i]
  (some (fn [[name value]]
          (let [end (+ i (count name))]
            (when (and (starts-with-at? text i name)
                       (or (>= end (count text))
                           (not (word-char? (char-at text end)))))
              [value end])))
        entries))

(defn- scripture-link [label anchor]
  [:a {:href (str scripture-base-url "#" anchor)} label])

(defn- chapter-anchor [slug chapter]
  (str slug "-" chapter))

(defn- verse-anchor [slug chapter verse]
  (str slug "-" chapter "-" verse))

(defn- match-verse-range
  "Extend a matched verse into a range if one follows, else emit a single link."
  [text verse-end slug chapter anchor label]
  (let [len (count text)]
    (if (and (< verse-end len) (range-separator? (char-at text verse-end)))
      (let [[first-n second-end] (scan-digits text (inc verse-end))]
        (cond
          (not first-n)
          [[(scripture-link label anchor)] verse-end]

          (and (< second-end len) (= \: (char-at text second-end)))
          ;; Cross-chapter: "John 15:18-16:4"
          (let [[second-n verse2-end] (scan-digits text (inc second-end))]
            (if (not second-n)
              [[(scripture-link label anchor)] verse-end]
              [[(scripture-link label anchor)
                (str (char-at text verse-end))
                (scripture-link (subs text (inc verse-end) verse2-end)
                                (verse-anchor slug first-n second-n))]
               verse2-end]))

          :else
          ;; Within one chapter: "Genesis 1:1-3"
          [[(scripture-link label anchor)
            (str (char-at text verse-end))
            (scripture-link (subs text (inc verse-end) second-end)
                            (verse-anchor slug chapter first-n))]
           second-end]))
      [[(scripture-link label anchor)] verse-end])))

(defn- match-chapter-range
  "Extend a matched chapter into a chapter range if one follows."
  [text chapter-end slug anchor label]
  (let [len (count text)]
    (if (and (< chapter-end len) (range-separator? (char-at text chapter-end)))
      (let [[second-n second-end] (scan-digits text (inc chapter-end))]
        (if (or (not second-n)
                ;; A verse follows, so this was not a chapter range.
                (and (< second-end len) (= \: (char-at text second-end))))
          [[(scripture-link label anchor)] chapter-end]
          [[(scripture-link label anchor)
            (str (char-at text chapter-end))
            (scripture-link (subs text (inc chapter-end) second-end)
                            (chapter-anchor slug second-n))]
           second-end]))
      [[(scripture-link label anchor)] chapter-end])))

(defn- match-reference-at
  "Try to read a scripture reference starting at I.
Returns [nodes end] or nil. Both ends of a range become their own link, so
either end of \"Genesis 1:1-3\" can be followed to the verse it names."
  [text i]
  (when-let [[slug book-end] (match-name-at scripture-books text i)]
    ;; The book name must be followed by a space and a chapter.
    (let [sep-end (+ book-end (count (re-find #"^ *" (subs text book-end))))]
      (when (not= sep-end book-end)
        (let [[chapter chapter-end] (scan-digits text sep-end)]
          (when chapter
            (let [head-label (subs text i chapter-end)]
              (if (and (< chapter-end (count text)) (= \: (char-at text chapter-end)))
                ;; Book chapter:verse, optionally a range.
                (let [[verse verse-end] (scan-digits text (inc chapter-end))]
                  (if (not verse)
                    ;; A colon that ends a clause ("since Romans 2:") rather
                    ;; than introducing a verse -- still a perfectly good
                    ;; chapter reference.
                    (match-chapter-range text chapter-end slug
                                         (chapter-anchor slug chapter) head-label)
                    (match-verse-range text verse-end slug chapter
                                       (verse-anchor slug chapter verse)
                                       (subs text i verse-end))))
                ;; Book chapter, optionally a chapter range.
                (match-chapter-range text chapter-end slug
                                     (chapter-anchor slug chapter) head-label)))))))))

(defn- candidate-re
  "Pattern for the positions a linker must look at: a word start whose character
can begin one of NAMES. Every other index is one the original char-by-char scan
would just step past."
  [names]
  (re-pattern (str "(?<![\\p{L}\\p{Nd}])["
                   (apply str (map #(format "\\u%04X" (int (first %))) (distinct names)))
                   "]")))

(defn- linkify-string-with
  "Split TEXT into a seq of plain strings and link nodes.
MATCH-AT is tried at each word start that START-RE finds and returns [nodes end]
for a match, or nil."
  [match-at start-re ^String text]
  (let [len (count text)
        m (re-matcher start-re text)
        flush-text (fn [nodes plain-start end]
                     (if (= plain-start end) nodes (conj nodes (subs text plain-start end))))]
    (loop [i 0 plain-start 0 nodes []]
      (if (or (>= i len) (not (.find m (int i))))
        (flush-text nodes plain-start len)
        (let [c (.start m)]
          (if-let [[matched end] (match-at text c)]
            (recur end end (into (flush-text nodes plain-start c) matched))
            (recur (inc c) plain-start nodes)))))))

(def ^:private scripture-start-re (candidate-re (map first scripture-books)))

(defn- linkify-scripture-string
  "Split TEXT into plain strings and scripture link nodes."
  [text]
  (linkify-string-with match-reference-at scripture-start-re text))

(def ^:private opaque-tags
  ;; Nodes whose contents must never be touched: existing links (nesting an <a>
  ;; is invalid), code, raw passthrough, and headings (add-heading-anchors wraps
  ;; those in an <a> afterwards, which would nest too). Attribute maps are
  ;; never walked, and hiccup2 raw strings are not vectors.
  #{:a :code :pre :script :style :h1 :h2 :h3 :h4 :h5 :h6})

(defn- linkify-node
  "Return a seq of nodes replacing NODE, applying SPLIT-TEXT to its prose."
  [split-text node]
  (cond
    (string? node) (split-text node)
    (element? node) (if (opaque-tags (first node))
                      [node]
                      [(into [(first node)] (mapcat #(linkify-node split-text %)) (rest node))])
    (sequential? node) [(seq (into [] (mapcat #(linkify-node split-text %)) node))]
    :else [node]))

(defn- linkify-nodes [split-text nodes]
  (into [] (mapcat #(linkify-node split-text %)) nodes))

;;; ---------------------------------------------------------------------------
;;; Confession reference linking
;;;
;;; Turns bare confessional citations ("LBCF 23.4", "WCF 22", "1689 ch. 23") into
;;; links to baptistconfession.org, which hosts both confessions one paragraph
;;; per page. Mirrors the scripture linker above and shares its tree walk.
;;; ---------------------------------------------------------------------------

(def ^:private confession-base-url "https://baptistconfession.org/")

(def ^:private confessions
  ;; [name url-path-prefix], longest name first so "Westminster Confession"
  ;; is never truncated to a shorter alias and "2LBCF" wins over "LBCF".
  (sort-by #(- (count (first %)))
           [["Second London Baptist Confession" ""]
            ["Westminster Confession" "wcf/"]
            ["Baptist Confession" ""]
            ["2LBCF" ""]
            ["LBCF" ""]
            ["WCF" "wcf/"]
            ["1689" ""]]))

(defn- skip-spaces [text i]
  (+ i (count (re-find #"^ *" (subs text i)))))

(defn- skip-confession-year
  "Skip a parenthesized year, as in \"Second London Baptist Confession (1689) ch. 23\"."
  [text i]
  (let [j (skip-spaces text i)]
    (if (and (< j (count text)) (= \( (char-at text j)))
      (let [[year year-end] (scan-digits text (inc j))]
        (if (and year (< year-end (count text)) (= \) (char-at text year-end)))
          (inc year-end)
          i))
      i)))

(defn- skip-chapter-word
  "Skip a \"ch.\", \"chap.\" or \"chapter\" lead-in before the chapter number."
  [text i]
  (let [j (skip-spaces text i)]
    (cond
      (starts-with-at? text j "chapter") (+ j 7)
      (starts-with-at? text j "chap.") (+ j 5)
      (starts-with-at? text j "ch.") (+ j 3)
      :else i)))

(defn- confession-link [label path chapter paragraph]
  [:a {:href (str confession-base-url path chapter "." paragraph)} label])

(defn- match-confession-at
  "Try to read a confessional citation starting at I.
Returns [nodes end] or nil. A chapter-only citation links to that chapter's
first paragraph, since the source site publishes no chapter-level page."
  [text i]
  (when-let [[path name-end] (match-name-at confessions text i)]
    (let [after-year (skip-confession-year text name-end)
          after-word (skip-chapter-word text after-year)
          number-start (skip-spaces text after-word)]
      ;; A name on its own is not a citation -- there is nothing to link to.
      (when (not= number-start name-end)
        (let [[chapter chapter-end] (scan-digits text number-start)]
          (when chapter
            ;; Only treat "." as a paragraph separator when a digit follows,
            ;; so a citation ending a sentence ("WCF 23.") stays intact.
            (let [separated? (and (< (inc chapter-end) (count text))
                                  (= \. (char-at text chapter-end))
                                  (Character/isDigit (char-at text (inc chapter-end))))
                  [paragraph paragraph-end] (if separated?
                                              (scan-digits text (inc chapter-end))
                                              [nil chapter-end])]
              [[(confession-link (subs text i paragraph-end) path chapter (or paragraph 1))]
               paragraph-end])))))))

(def ^:private confession-start-re (candidate-re (map first confessions)))

(defn- linkify-confession-string
  "Split TEXT into plain strings and confession link nodes."
  [text]
  (linkify-string-with match-confession-at confession-start-re text))

(def ^:private heading-tags #{:h1 :h2 :h3 :h4 :h5 :h6})

(defn- contains-link?
  "True if NODE contains an anchor element anywhere inside it."
  [node]
  (cond
    (tagged? :a node) true
    (string? node) false
    (element? node) (boolean (some contains-link? (rest node)))
    (sequential? node) (boolean (some contains-link? node))
    :else false))

(defn- add-heading-anchors
  "Recursively process nodes to add anchor links to heading tags (h1-h6).
A heading carrying an explicit {#id} keeps that id; otherwise the id is derived
from the heading text. A heading that already contains a link carries its id on
the heading element instead, since nesting an <a> inside an <a> is invalid."
  [node]
  (cond
    (and (element? node) (heading-tags (first node)))
    (let [[tag & content] node
          attrs (when (map? (first content)) (first content))
          body (if attrs (rest content) content)
          id (or (:id attrs) (text->id (text-from-hiccup (into [tag] body))))]
      (if (some contains-link? body)
        (into [tag {:id id}] body)
        [tag (into [:a {:id id :href (str "#" id) :class "list-item-internal-link"}] body)]))
    (element? node) (mapv add-heading-anchors node)
    (sequential? node) (seq (mapv add-heading-anchors node))
    :else node))

(def ^:private default-head
  [[:meta {:charset "UTF-8"}]
   [:meta {:name "viewport" :content "width=device-width, initial-scale=1"}]
   [:link {:rel "stylesheet" :href "/shared/styles/openword-theme.css"}]
   [:title "Page"]])

(defn md->html
  "Read markdown from IN (anything slurp accepts: a path, file or reader), skip
YAML-style frontmatter, and write HTML to the writer OUT (default *out*).
If FULL-PAGE? is true, wrap in a complete HTML document with DOCTYPE, head, and body.
Options:
  :head                  Hiccup nodes for the head tag.
  :add-heading-anchors?  wrap heading tags with clickable anchor links (default true).
  :scripture-links?      link bare scripture citations in prose (default true).
  :confession-links?     link bare confession citations in prose (default true).
  :frontmatter-title?    prepend an h1 from title and h2 from subtitle in frontmatter.
  :extra-body-prefix     Hiccup nodes prepended before the content (e.g. a backlink header).
  :extra-body-suffix     Hiccup nodes appended after the content."
  ([in] (md->html in *out* false))
  ([in out] (md->html in out false))
  ([in ^java.io.Writer out full-page? & {:keys [head add-heading-anchors? scripture-links?
                                                 confession-links? frontmatter-title?
                                                 extra-body-prefix extra-body-suffix]
                                          :or {head default-head
                                               add-heading-anchors? true
                                               scripture-links? true
                                               confession-links? true}}]
   (let [lines (read-lines in)
         fm (parse-frontmatter lines)
         nodes (resolve-footnotes (resolve-reference-links (parse-markdown (expand-word-count (drop-frontmatter lines)))))
         process-nodes (fn [ns-to-process]
                         ;; A page opts out with "scripture-links: false" in its frontmatter --
                         ;; the generated Bible pages do, since linking scripture to itself
                         ;; would add tens of thousands of self-references.
                         (let [scripture-nodes (if (and scripture-links? (not= "false" (:scripture-links fm)))
                                                 (linkify-nodes linkify-scripture-string ns-to-process)
                                                 ns-to-process)
                               ;; Confessional citations ("LBCF 23.4", "WCF 22") link out the same way;
                               ;; a page opts out with "confession-links: false" in its frontmatter.
                               linked-nodes (if (and confession-links? (not= "false" (:confession-links fm)))
                                              (linkify-nodes linkify-confession-string scripture-nodes)
                                              scripture-nodes)]
                           (if add-heading-anchors?
                             (mapv add-heading-anchors linked-nodes)
                             (vec linked-nodes))))]
     (if full-page?
       (let [[title-nodes content-nodes]
             (cond
               (and frontmatter-title? (or (seq (:title fm)) (seq (:subtitle fm))))
               [(cond-> []
                  (seq (:title fm)) (conj [:h1 (:title fm)])
                  (seq (:subtitle fm)) (conj [:h2 (:subtitle fm)]))
                nodes]

               (and (seq nodes) (vector? (first nodes)) (= :h1 (ffirst nodes)))
               [[(first nodes)] (rest nodes)]

               :else
               [[] nodes])
             processed-title (process-nodes title-nodes)
             processed-content (process-nodes content-nodes)
             prefix-vec (vec (remove nil? extra-body-prefix))
             [header-node rest-prefix] (if (and (seq prefix-vec)
                                                (vector? (first prefix-vec))
                                                (= :header (ffirst prefix-vec)))
                                         [(first prefix-vec) (subvec prefix-vec 1)]
                                         [nil prefix-vec])
             final-header (html/merge-title-into-header header-node processed-title)
             main-node (into [:main {:tabindex "-1"}]
                             (concat rest-prefix processed-content))
             body-nodes (cond-> []
                          final-header (conj final-header)
                          true (conj main-node)
                          (seq extra-body-suffix) (into (remove nil? extra-body-suffix))
                          true (conj (h/raw html/focus-main-js)))]
         (.write out (str (h/html (list (h/raw "<!DOCTYPE html>")
                                        [:html {:lang "en"}
                                         (into [:head] head)
                                         (into [:body] body-nodes)])))))
       (let [title-nodes (when frontmatter-title?
                           (cond-> []
                             (seq (:title fm)) (conj [:h1 (:title fm)])
                             (seq (:subtitle fm)) (conj [:h2 (:subtitle fm)])))
             body-nodes (concat extra-body-prefix
                                title-nodes
                                nodes
                                extra-body-suffix)
             processed-nodes (seq (process-nodes body-nodes))]
         (.write out (str (h/html processed-nodes))))))))
