;; Copyright (C) 2026
;;
;; Unit tests for Bible book lookup, anchor parity, and Brenton LXX parsing.
;;
;; Usage (from the repo root):
;;   bb scripts/lib/test/bible/test.clj
;;   bb scripts/lib/test/bible/test.clj --regenerate

(ns scripts.lib.test.bible.test
  (:require [clojure.java.io :as io]
            [scripts.lib.bible :as bible]))

(def ^:private failures (atom 0))
(def ^:private passes (atom 0))

(defn- assert-true [label pred]
  (if pred
    (do (swap! passes inc)
        (println (str "PASS " label)))
    (do (swap! failures inc)
        (println (str "FAIL " label)))))

(defn- assert-eq [label expected actual]
  (if (= expected actual)
    (do (swap! passes inc)
        (println (str "PASS " label)))
    (do (swap! failures inc)
        (println (str "FAIL " label "\n  expected: " (pr-str expected) "\n  actual:   " (pr-str actual))))))

(defn- assert-throws [label f]
  (let [threw? (try (f) false
                    (catch clojure.lang.ExceptionInfo _ true))]
    (assert-true label threw?)))

(defn- with-temp-file [content f]
  (let [tmp (java.io.File/createTempFile "bible-test-" ".txt")]
    (try
      (spit tmp content)
      (f (.getPath tmp))
      (finally
        (io/delete-file tmp true)))))

(defn- run-tests []
  (assert-eq "bible-books retains the 66 canonical books"
             66
             (count bible/bible-books))
  (assert-eq "deuterocanonical-books holds 14 books"
             14
             (count bible/deuterocanonical-books))
  (assert-true "deuterocanonical books are excluded from bible-books"
               (nil? (bible/book-by-display-name "Tobit")))

  (let [brenton (bible/version-by-id "brenton")
        [headers verses] (bible/parse-bible-file brenton)
        anchors (map bible/verse-anchor-id verses)
        unique-anchors (set anchors)
        book-names (distinct (map (comp bible/book-display-name bible/verse-book) verses))
        by-anchor (into {} (map (juxt bible/verse-anchor-id identity) verses))]
    (assert-eq "brenton header has 1 attribution line" 1 (count headers))
    (assert-eq "brenton parses all 28,616 verses" 28616 (count verses))
    (assert-eq "brenton spans 52 books" 52 (count book-names))
    (assert-eq "brenton anchors are all unique" (count verses) (count unique-anchors))
    (doseq [id ["genesis-1-1" "1-samuel-3-10" "psalm-1-1" "song-of-solomon-1-1"
                "esther-2-1" "daniel-1-1" "1-kings-2-35" "1-kings-2-35a"
                "esther-1-1" "esther-1-1b" "tobit-1-1" "prayer-of-manasseh-1-1"
                "4-maccabees-18-24"]]
      (assert-true (str "brenton contains anchor " id)
                   (contains? unique-anchors id)))
    (assert-eq "brenton PRO 30:1 parses with empty text"
               ""
               (bible/verse-text (get by-anchor "proverbs-30-1")))
    (assert-eq "brenton EZE 11:7 restores space in 'this city'"
               true
               (.contains (bible/verse-text (get by-anchor "ezekiel-11-7")) "this city is the caldron"))
    (assert-eq "brenton LAM 1:1 drops empty bracket artifact"
               true
               (.startsWith (bible/verse-text (get by-anchor "lamentations-1-1")) "Aleph. How does")))

  (with-temp-file "Header\nGEN 1:1 In the [beginning] God made.\n"
    (fn [path]
      (let [v (bible/->Version "brenton" "Test" path "" 1 1)]
        (assert-throws "markdown-active bracket in Brenton source fails loudly"
                       #(bible/parse-bible-file v)))))

  (with-temp-file "Header\nZZZ 1:1 Unknown book.\n"
    (fn [path]
      (let [v (bible/->Version "brenton" "Test" path "" 1 1)]
        (assert-throws "unknown Brenton book abbreviation fails loudly"
                       #(bible/parse-bible-file v)))))

  (with-temp-file "Header\nGEN 1:1ab Bad verse.\n"
    (fn [path]
      (let [v (bible/->Version "brenton" "Test" path "" 1 1)]
        (assert-throws "malformed Brenton verse suffix fails loudly"
                       #(bible/parse-bible-file v)))))

  (println (str "Bible tests: " @passes " passed, " @failures " failed"))
  (zero? @failures))

(let [mode (or (first *command-line-args*) "test")]
  (case mode
    "--regenerate" (System/exit 0)
    "test" (System/exit (if (run-tests) 0 1))
    (do (binding [*out* *err*]
          (println (str "Unknown mode: " mode " (expected: test | --regenerate)")))
        (System/exit 2))))
