(ns scripts.lib.dirs
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [scripts.lib.md :as md]
            [scripts.lib.text :as text]))

(defn- string-numeric? [s]
  (every? #(Character/isDigit (char %)) s))

(defn- capitalize-words
  "Guile's string-capitalize: uppercase the first letter of every run of
letters and lowercase the rest, so \"2nd\" becomes \"2Nd\"."
  [s]
  (str/replace s #"\p{L}+"
               (fn [word]
                 (str (Character/toUpperCase (.charAt ^String word 0))
                      (text/downcase (subs word 1))))))

(defn dir-name->display-name
  "Convert a directory name like '08-ruth' or '47-2-corinthians' to a display
name like 'Ruth' or '2 Corinthians', stripping a leading numeric catalog prefix."
  [name]
  (let [dash-pos (str/index-of name "-")
        rest-name (if (and dash-pos (string-numeric? (subs name 0 dash-pos)))
                    (subs name (inc dash-pos))
                    name)]
    (str/join " " (map #(if (string-numeric? %) % (capitalize-words %))
                       (str/split rest-name #"-" -1)))))

(defn list-subdirs
  "Return a sorted list of subdirectory names inside DIR."
  [dir]
  (sort (filter #(.isDirectory (io/file dir %)) (.list (io/file dir)))))

(def ^:private ignored-md-files #{"body.md" "README.md" "AGENTS.md" "CLAUDE.md"})

(defn list-md-files
  "Return a sorted list of .md filenames in DIR, excluding body/README/AGENTS/CLAUDE."
  [dir]
  (sort (filter #(and (str/ends-with? % ".md") (not (ignored-md-files %)))
                (.list (io/file dir)))))

(defn read-frontmatter-title
  "Read the 'title:' value from YAML frontmatter in the file at PATH.
Returns a string, or nil if no frontmatter or no title key is found."
  [path]
  (:title (md/read-frontmatter path)))

(defn read-frontmatter-display-title
  "Read the display title from YAML frontmatter in the file at PATH: prefers
'subtitle:' when present and non-empty, otherwise falls back to 'title:'.
Returns a string, or nil if neither is found."
  [path]
  (let [fm (md/read-frontmatter path)]
    (or (not-empty (:subtitle fm))
        (not-empty (:title fm)))))
