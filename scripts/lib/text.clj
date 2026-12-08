;; Copyright (C) 2026
;;
;; Small text helpers shared by the markdown renderer and the modules that need
;; to agree with it on anchor ids. This lives apart from scripts.lib.md so the
;; Bible book table can derive slugs the renderer's own way without the two
;; namespaces requiring each other.
;;
;; The trim and downcase helpers reproduce Guile's srfi-13 behavior, which the
;; rendered output depends on: "whitespace" is the Unicode White_Space set
;; (Java's Character/isWhitespace and clojure.string/trim skip NBSP and friends),
;; and case mapping is the simple per-code-point one (no final sigma rule).

(ns scripts.lib.text
  (:require [clojure.string :as str]))

(def whitespace-chars
  "Regex character-class body matching Guile's char-set:whitespace."
  "\\t\\n\\x0B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000")

(def ^:private whitespace-re (re-pattern (str "[" whitespace-chars "]")))
(def ^:private leading-re (re-pattern (str "\\A[" whitespace-chars "]+")))
(def ^:private trailing-re (re-pattern (str "[" whitespace-chars "]+\\z")))

(defn trim-left [s] (str/replace s leading-re ""))
(defn trim-right [s] (str/replace s trailing-re ""))
(defn trim [s] (trim-right (trim-left s)))

(defn downcase
  "Lowercase S one code point at a time, as Guile's string-downcase does."
  [^String s]
  (let [sb (StringBuilder.)]
    (doseq [cp (.toArray (.codePoints s))]
      (.appendCodePoint sb (Character/toLowerCase (int cp))))
    (str sb)))

(defn text->id
  "Convert text to a URL-friendly ID (lowercase, spaces to hyphens)."
  [text]
  (downcase (str/replace text whitespace-re "-")))
