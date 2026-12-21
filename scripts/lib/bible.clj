;; Copyright (C) 2026

(ns scripts.lib.bible
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [scripts.lib.text :as text]))

;;; ---------------------------------------------------------------------------
;;; Books
;;;
;;; The display name is the single canonical name set shared by every version,
;;; so a given verse resolves to the same anchor id no matter which version's
;;; page it appears on (KJV "Psa" and "SSol" become "Psalm" and "Song of
;;; Solomon", matching the Berean Standard Bible's own names).
;;; ---------------------------------------------------------------------------

(defrecord Book [order display-name kjv-abbrev])

(defn book? [x] (instance? Book x))
(def book-order :order)
(def book-display-name :display-name)
(def book-kjv-abbrev :kjv-abbrev)

(def ^:private book-table
  ;; [display-name kjv-abbreviation], in canonical order.
  [["Genesis" "Ge"]
   ["Exodus" "Exo"]
   ["Leviticus" "Lev"]
   ["Numbers" "Num"]
   ["Deuteronomy" "Deu"]
   ["Joshua" "Josh"]
   ["Judges" "Jdgs"]
   ["Ruth" "Ruth"]
   ["1 Samuel" "1Sm"]
   ["2 Samuel" "2Sm"]
   ["1 Kings" "1Ki"]
   ["2 Kings" "2Ki"]
   ["1 Chronicles" "1Chr"]
   ["2 Chronicles" "2Chr"]
   ["Ezra" "Ezra"]
   ["Nehemiah" "Neh"]
   ["Esther" "Est"]
   ["Job" "Job"]
   ["Psalm" "Psa"]
   ["Proverbs" "Prv"]
   ["Ecclesiastes" "Eccl"]
   ["Song of Solomon" "SSol"]
   ["Isaiah" "Isa"]
   ["Jeremiah" "Jer"]
   ["Lamentations" "Lam"]
   ["Ezekiel" "Eze"]
   ["Daniel" "Dan"]
   ["Hosea" "Hos"]
   ["Joel" "Joel"]
   ["Amos" "Amos"]
   ["Obadiah" "Obad"]
   ["Jonah" "Jonah"]
   ["Micah" "Mic"]
   ["Nahum" "Nahum"]
   ["Habakkuk" "Hab"]
   ["Zephaniah" "Zep"]
   ["Haggai" "Hag"]
   ["Zechariah" "Zec"]
   ["Malachi" "Mal"]
   ["Matthew" "Mat"]
   ["Mark" "Mark"]
   ["Luke" "Luke"]
   ["John" "John"]
   ["Acts" "Acts"]
   ["Romans" "Rom"]
   ["1 Corinthians" "1Cor"]
   ["2 Corinthians" "2Cor"]
   ["Galatians" "Gal"]
   ["Ephesians" "Eph"]
   ["Philippians" "Phi"]
   ["Colossians" "Col"]
   ["1 Thessalonians" "1Th"]
   ["2 Thessalonians" "2Th"]
   ["1 Timothy" "1Tim"]
   ["2 Timothy" "2Tim"]
   ["Titus" "Titus"]
   ["Philemon" "Phmn"]
   ["Hebrews" "Heb"]
   ["James" "Jas"]
   ["1 Peter" "1Pet"]
   ["2 Peter" "2Pet"]
   ["1 John" "1Jn"]
   ["2 John" "2Jn"]
   ["3 John" "3Jn"]
   ["Jude" "Jude"]
   ["Revelation" "Rev"]])

(def ^:private deuterocanonical-book-table
  ;; [display-name brenton-vpl-abbrev] for books absent from the 66-book canon.
  ;; Kept out of `bible-books` so scripts.lib.md does not auto-link these names
  ;; to /bible/versions/bsb/text/, where they do not exist.
  [["Tobit" "TOB"]
   ["Judith" "JDT"]
   ["Wisdom of Solomon" "WIS"]
   ["Sirach" "SIR"]
   ["Baruch" "BAR"]
   ["Epistle of Jeremy" "EPJ"]
   ["Susanna" "SUS"]
   ["Bel and the Dragon" "BEL"]
   ["1 Maccabees" "1MA"]
   ["2 Maccabees" "2MA"]
   ["1 Esdras" "1ES"]
   ["Prayer of Manasseh" "PRM"]
   ["3 Maccabees" "3MA"]
   ["4 Maccabees" "4MA"]])

(def ^:private brenton-canonical-abbrevs
  ;; Maps Brenton VPL codes for overlapping OT books to canonical display names
  ;; in `book-table`. Brenton's EZR combines Ezra (ch. 1-10) and Nehemiah
  ;; (ch. 11-23), and ESG/DNG include the Greek additions to Esther/Daniel.
  {"GEN" "Genesis"
   "EXO" "Exodus"
   "LEV" "Leviticus"
   "NUM" "Numbers"
   "DEU" "Deuteronomy"
   "JOS" "Joshua"
   "JDG" "Judges"
   "RUT" "Ruth"
   "1SA" "1 Samuel"
   "2SA" "2 Samuel"
   "1KI" "1 Kings"
   "2KI" "2 Kings"
   "1CH" "1 Chronicles"
   "2CH" "2 Chronicles"
   "EZR" "Ezra"
   "JOB" "Job"
   "PSA" "Psalm"
   "PRO" "Proverbs"
   "ECC" "Ecclesiastes"
   "SOL" "Song of Solomon"
   "ISA" "Isaiah"
   "JER" "Jeremiah"
   "LAM" "Lamentations"
   "EZE" "Ezekiel"
   "HOS" "Hosea"
   "JOE" "Joel"
   "AMO" "Amos"
   "OBA" "Obadiah"
   "JON" "Jonah"
   "MIC" "Micah"
   "NAH" "Nahum"
   "HAB" "Habakkuk"
   "ZEP" "Zephaniah"
   "HAG" "Haggai"
   "ZEC" "Zechariah"
   "MAL" "Malachi"
   "ESG" "Esther"
   "DNG" "Daniel"})

(def bible-books
  (mapv (fn [[display-name kjv-abbrev] order] (->Book order display-name kjv-abbrev))
        book-table
        (iterate inc 1)))

(def deuterocanonical-books
  (mapv (fn [[display-name _] order] (->Book order display-name nil))
        deuterocanonical-book-table
        (iterate inc (inc (count bible-books)))))

(defn book-slug
  "Return the URL slug for BOOK, e.g. \"1 Samuel\" -> \"1-samuel\".
Derived with the same rule the markdown renderer uses for heading ids, so a
chapter heading and its verses share a consistent anchor namespace."
  [book]
  (text/text->id (book-display-name book)))

(defn book-by-display-name
  "Look up a book by its canonical display name, or nil."
  [name]
  (some #(when (= (book-display-name %) name) %) bible-books))

(defn book-by-kjv-abbrev
  "Look up a book by its KJV source abbreviation, or nil."
  [abbrev]
  (some #(when (= (book-kjv-abbrev %) abbrev) %) bible-books))

(def ^:private brenton-books-by-abbrev
  (merge
   (into {} (map (fn [[abbrev display-name]]
                   [abbrev (or (book-by-display-name display-name)
                               (throw (ex-info (str "unknown canonical book for Brenton abbrev " (pr-str abbrev))
                                               {:abbrev abbrev :display-name display-name})))]))
         brenton-canonical-abbrevs)
   (into {} (map (fn [[_ abbrev] book] [abbrev book])
                 deuterocanonical-book-table
                 deuterocanonical-books))))

(defn book-by-brenton-abbrev
  "Look up a book by its Brenton VPL abbreviation (e.g. \"GEN\", \"ESG\", \"1MA\"), or nil."
  [abbrev]
  (get brenton-books-by-abbrev abbrev))

;;; ---------------------------------------------------------------------------
;;; Verses
;;; ---------------------------------------------------------------------------

(defrecord Verse [book chapter number text])

(defn verse? [x] (instance? Verse x))
(defn make-verse [book chapter number text] (->Verse book chapter number text))
(def verse-book :book)
(def verse-chapter :chapter)
(def verse-number :number)
(def verse-text :text)

(defn verse-anchor-id
  "Return the anchor id for VERSE, e.g. \"1-samuel-3-10\"."
  [verse]
  (str (book-slug (verse-book verse)) "-" (verse-chapter verse) "-" (verse-number verse)))

;;; ---------------------------------------------------------------------------
;;; Versions
;;; ---------------------------------------------------------------------------

;; header-line-count: leading lines of the source that are not verses.
;; attribution-line-count: how many of those are attribution prose worth
;; reproducing on the rendered page. The BSB's third header line is a
;; tab-separated column header, not attribution.
(defrecord Version [id title source-path output-path header-line-count attribution-line-count])

(defn version? [x] (instance? Version x))
(def version-id :id)
(def version-title :title)
(def version-source-path :source-path)
(def version-output-path :output-path)
(def version-header-line-count :header-line-count)
(def version-attribution-line-count :attribution-line-count)

(def bible-versions
  [(->Version "bsb"
              "Berean Standard Bible"
              "assets/bible/data/versions/bsb.txt"
              "templates/bible/versions/bsb/text/index.md"
              3
              2)
   (->Version "kjv"
              "King James Version"
              "assets/bible/data/versions/kjv.txt"
              "templates/bible/versions/kjv/text/index.md"
              1
              1)
   (->Version "brenton"
              "Brenton Septuagint Translation"
              "assets/bible/data/versions/brenton.txt"
              "templates/bible/versions/brenton/text/index.md"
              1
              1)])

(defn version-by-id
  "Look up a version by its short id (\"bsb\", \"kjv\", \"brenton\"), or nil."
  [id]
  (some #(when (= (version-id %) id) %) bible-versions))

;;; ---------------------------------------------------------------------------
;;; Page URLs
;;; ---------------------------------------------------------------------------

(defn text-url
  "Return the URL of VERSION's full-text page or, given PATH-PARTS (book slug,
chapter, verse number), of the narrower view they name."
  [version & path-parts]
  (str "/bible/versions/" (version-id version) "/text/"
       (apply str (map #(str % "/") path-parts))))

;; Some sources keep a placeholder row for verses their editors judge to be later
;; additions -- the reference is present, the text is empty (16 such rows in the
;; BSB, none in the KJV). Keeping the slot preserves both the surrounding verse
;; numbering and cross-version anchor parity, so a link to the reference still
;; resolves on either version's page.
(defn omitted-verse-note
  "Return the note shown in place of a verse VERSION has no text for."
  [version]
  (case (version-id version)
    ;; Brenton's LXX places Proverbs 30 inside chapter 24 rather than omitting it.
    "brenton" "Not placed at this location in the Septuagint; see chapter 24."
    "Not found in the earliest manuscripts."))

;;; ---------------------------------------------------------------------------
;;; Parsing
;;; ---------------------------------------------------------------------------

(defn- parse-error [path line-number line message]
  (throw (ex-info (str path ":" line-number ": " message "\n  line: " (pr-str line))
                  {:path path :line-number line-number})))

(defn- index-of [^String s ^String needle]
  (let [i (.indexOf s needle)] (when-not (neg? i) i)))

(defn- parse-reference
  "Split a \"<book><sep><chapter>:<verse>\" REFERENCE into [book-name chapter verse].
Handles both \"Genesis 1:1\" and \"Ge1:1\" by scanning back from the colon over
the chapter digits, which leaves the book name as whatever precedes them."
  [path line-number line ^String reference]
  (let [colon (or (index-of reference ":")
                  (parse-error path line-number line "verse reference has no ':' separator"))
        chapter-start (loop [i colon]
                        (if (and (pos? i) (Character/isDigit (.charAt reference (dec i))))
                          (recur (dec i))
                          i))]
    (when (= chapter-start colon)
      (parse-error path line-number line "verse reference has no chapter number"))
    (let [book-name (text/trim-right (subs reference 0 chapter-start))
          chapter (parse-long (subs reference chapter-start colon))
          verse (parse-long (subs reference (inc colon)))]
      (when (= "" book-name)
        (parse-error path line-number line "verse reference has no book name"))
      (when-not (and chapter verse)
        (parse-error path line-number line "verse reference has a non-numeric chapter or verse"))
      [book-name chapter verse])))

(defn- parse-bsb-line
  "Parse a tab-separated BSB line: \"Genesis 1:1\\tIn the beginning...\"."
  [path line-number line]
  (let [tab (or (index-of line "\t")
                (parse-error path line-number line "expected a tab between reference and verse text"))
        reference (text/trim (subs line 0 tab))
        verse-text (text/trim (subs line (inc tab)))
        [book-name chapter verse] (parse-reference path line-number line reference)
        book (or (book-by-display-name book-name)
                 (parse-error path line-number line
                              (str "unrecognized book name " (pr-str book-name))))]
    (make-verse book chapter verse verse-text)))

(defn- parse-kjv-line
  "Parse a space-separated KJV line: \"Ge1:1 In the beginning...\"."
  [path line-number line]
  (let [space (or (index-of line " ")
                  (parse-error path line-number line "expected a space between reference and verse text"))
        reference (subs line 0 space)
        verse-text (text/trim (subs line (inc space)))
        [book-name chapter verse] (parse-reference path line-number line reference)
        book (or (book-by-kjv-abbrev book-name)
                 (parse-error path line-number line
                              (str "unrecognized book abbreviation " (pr-str book-name))))]
    (make-verse book chapter verse verse-text)))

(defn- parse-brenton-line
  "Parse a Brenton VPL line: \"GEN 1:1 In the beginning...\" or \"PRO 30:1\".
Accepts lettered LXX verses such as \"1KI 2:35a\" and keeps the suffix so
each verse retains a unique anchor id."
  [path line-number line]
  (let [book-end (or (index-of line " ")
                     (parse-error path line-number line "expected a space after book abbreviation"))
        abbrev (subs line 0 book-end)
        rest-line (subs line (inc book-end))
        text-sep (index-of rest-line " ")
        cv (if text-sep (subs rest-line 0 text-sep) rest-line)
        verse-text (if text-sep (text/trim (subs rest-line (inc text-sep))) "")
        colon (or (index-of cv ":")
                  (parse-error path line-number line "verse reference has no ':' separator"))
        chapter (parse-long (subs cv 0 colon))
        verse-str (subs cv (inc colon))]
    (when-not (and chapter (re-matches #"\d+[a-z]?" verse-str))
      (parse-error path line-number line "verse reference has an invalid chapter or verse"))
    (let [verse (if (re-matches #"\d+" verse-str) (parse-long verse-str) verse-str)
          book (or (book-by-brenton-abbrev abbrev)
                   (parse-error path line-number line
                                (str "unrecognized book abbreviation " (pr-str abbrev))))]
      (make-verse book chapter verse verse-text))))

(defn- line-parser-for [version path]
  (case (version-id version)
    "bsb" parse-bsb-line
    "kjv" parse-kjv-line
    "brenton" parse-brenton-line
    (throw (ex-info (str "no line parser for version " (pr-str (version-id version)) " (" path ")")
                    {:version (version-id version)}))))

;; Characters the markdown renderer would reinterpret. It has no backslash
;; escape, so there is no safe way to emit these -- fail loudly instead of
;; silently producing mangled output if a source text ever grows one.
(def ^:private markdown-active-re #"[*_\[\]`{}]")

(defn- check-verse-text [path line-number line verse]
  (when (re-find markdown-active-re (verse-text verse))
    (parse-error path line-number line
                 "verse text contains a markdown-active character (*_[]`{}) which the renderer cannot escape"))
  verse)

(defn parse-bible-file
  "Read VERSION's source file and return [headers verses]: the header lines
(source attribution, preserved verbatim) and the parsed verses.
Every non-header line must parse; anything unrecognized throws an error naming
the file, line number, and offending line."
  [version]
  (let [path (version-source-path version)]
    (when-not (.exists (io/file path))
      (throw (ex-info (str "missing Bible source text: " path
                           "\n  expected the plain-text version file to be present in the repository")
                      {:path path})))
    (let [parse-line (line-parser-for version path)
          header-count (version-header-line-count version)
          ;; Split on newline only, as Guile's read-line does.
          lines (str/split (slurp path) #"\n")]
      (loop [line-number 1 lines (seq lines) headers [] verses []]
        (if-let [[line & more] lines]
          (cond
            (<= line-number header-count)
            (recur (inc line-number) more (conj headers (text/trim line)) verses)

            (= "" (text/trim line))
            (recur (inc line-number) more headers verses)

            :else
            (recur (inc line-number) more headers
                   (conj verses (check-verse-text path line-number line
                                                  (parse-line path line-number line)))))
          [headers verses])))))
