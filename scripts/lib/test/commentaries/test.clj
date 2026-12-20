;; Copyright (C) 2026
;;
;; Unit tests for the John Gill commentary dataset and static page renderer.
;;
;; Usage (from the repo root):
;;   bb scripts/lib/test/commentaries/test.clj
;;   bb scripts/lib/test/commentaries/test.clj --regenerate

(ns scripts.lib.test.commentaries.test
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [scripts.lib.bible :as bible]
            [scripts.render-commentaries :as rc])
  (:import [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]))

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

(defn- delete-recursive! [^java.io.File f]
  (when (.isDirectory f)
    (doseq [c (.listFiles f)] (delete-recursive! c)))
  (.delete f))

(defn- run-tests []
  ;; 1. Dataset integrity against canonical scripts.lib.bible/bible-books
  (let [data (rc/load-commentary-gz "assets/bible/data/commentaries/john-gill.json.gz")
        books (:books data)
        canon (mapv (fn [bk] [(bible/book-order bk) (bible/book-slug bk) (bible/book-display-name bk)])
                    bible/bible-books)
        actual (mapv (fn [bk] [(:order bk) (:slug bk) (:name bk)]) books)
        ch-count (reduce + (map #(count (:chapters %)) books))
        v-count (reduce + (for [b books ch (:chapters b)] (count (:verses ch))))
        intros-ok (every? #(not (str/blank? (:introduction %))) books)]
    (assert-eq "dataset has 66 books" 66 (count books))
    (assert-eq "dataset book order/slugs/names match bible-books" canon actual)
    (assert-eq "dataset has 1189 chapters" 1189 ch-count)
    (assert-eq "dataset has 29707 verses" 29707 v-count)
    (assert-true "all 66 book introductions are non-empty" intros-ok)
    (let [idx (rc/build-verse-index books)]
      (assert-eq "verse index has 29707 entries" 29707 (count idx))
      (assert-true "verse index contains genesis 1:1" (contains? idx ["genesis" 1 1]))
      (assert-true "verse index excludes empty chapter 1 chronicles 11:1"
                   (not (contains? idx ["1-chronicles" 11 1])))))

  ;; 2. Scripture verse-reference linkification unit tests
  (let [base-url "/bible/commentaries/john-gill"
        valid #{["genesis" 1 1] ["genesis" 1 3] ["genesis" 3 24]
                ["job" 38 6] ["psalm" 23 1]
                ["song-of-solomon" 1 5] ["song-of-solomon" 5 1]
                ["1-kings" 16 34] ["2-chronicles" 34 14]
                ["zephaniah" 1 2] ["zephaniah" 1 6]
                ["john" 1 1] ["john" 1 14] ["john" 15 18] ["john" 16 4]
                ["acts" 13 9] ["philemon" 1 9]
                ["1-john" 1 1] ["jude" 1 14]}
        link (fn [slug ch v label]
               (str "<a href=\"" base-url "/" slug "/" ch "/" v "/\">" label "</a>"))
        linkify (fn [s] (rc/linkify-scripture-html s base-url valid))]
    ;; Single colon and dot references, including double space
    (assert-eq "single colon references"
               (str "See " (link "job" 38 6 "Job 38:6") " and See Gill on " (link "acts" 13 9 "Acts 13:9") ".")
               (linkify "See Job 38:6 and See Gill on Acts 13:9."))
    (assert-eq "numbered book reference"
               (str "Also " (link "1-john" 1 1 "1 John 1:1") ".")
               (linkify "Also 1 John 1:1."))
    (assert-eq "double space after book name"
               (str "Note on " (link "genesis" 1 1 "Gen  1:1") ".")
               (linkify "Note on Gen  1:1."))
    (assert-eq "single dot-separated reference"
               (str "Targum in " (link "genesis" 3 24 "Genesis 3.24") ".")
               (linkify "Targum in Genesis 3.24."))
    ;; Within-chapter and cross-chapter ranges
    (assert-eq "within-chapter hyphen range"
               (str "See " (link "genesis" 1 1 "Genesis 1:1") "-" (link "genesis" 1 3 "3") ".")
               (linkify "See Genesis 1:1-3."))
    (assert-eq "within-chapter en-dash range"
               (str "See " (link "genesis" 1 1 "Genesis 1:1") "\u2013" (link "genesis" 1 3 "3") ".")
               (linkify "See Genesis 1:1\u20133."))
    (assert-eq "within-chapter dot range"
               (str "See " (link "genesis" 1 1 "Genesis 1.1") "-" (link "genesis" 1 3 "3") ".")
               (linkify "See Genesis 1.1-3."))
    (assert-eq "e-Sword abbreviation range"
               (str "See " (link "zephaniah" 1 2 "Zep 1:2") "-" (link "zephaniah" 1 6 "6") ".")
               (linkify "See Zep 1:2-6."))
    (assert-eq "cross-chapter range"
               (str "See " (link "john" 15 18 "John 15:18") "-" (link "john" 16 4 "16:4") ".")
               (linkify "See John 15:18-16:4."))
    ;; Partial-invalid and fully invalid ranges
    (assert-eq "valid start with invalid end links start only (within-chapter)"
               (str "See " (link "genesis" 1 1 "Genesis 1:1") "-99.")
               (linkify "See Genesis 1:1-99."))
    (assert-eq "valid start with invalid end links start only (cross-chapter)"
               (str "See " (link "john" 15 18 "John 15:18") "-16:99.")
               (linkify "See John 15:18-16:99."))
    (assert-eq "fully invalid range left unlinked"
               "See Genesis 99:1-3."
               (linkify "See Genesis 99:1-3."))
    ;; Book aliases and Gill e-Sword abbreviations
    (assert-eq "prose aliases and e-Sword abbreviations"
               (str (link "psalm" 23 1 "Psalms 23:1") "; "
                    (link "song-of-solomon" 1 5 "Song of Songs 1:5") "; "
                    (link "song-of-solomon" 1 5 "Sol 1:5") "; "
                    (link "jude" 1 14 "Jde 1:14") "; "
                    (link "philemon" 1 9 "Plm 1:9") "; "
                    (link "1-kings" 16 34 "Kg1 16:34") "; "
                    (link "2-chronicles" 34 14 "Ch2 34:14"))
               (linkify "Psalms 23:1; Song of Songs 1:5; Sol 1:5; Jde 1:14; Plm 1:9; Kg1 16:34; Ch2 34:14"))
    ;; Invalid / non-existent references left unlinked
    (assert-eq "digitization artifacts and non-verse refs left unlinked"
               "Golius, Colossians 144; ib. Colossians 70; Acts 1, scen. 1; Genesis 1.2.3; 1 Chronicles 11:1"
               (linkify "Golius, Colossians 144; ib. Colossians 70; Acts 1, scen. 1; Genesis 1.2.3; 1 Chronicles 11:1"))
    (assert-eq "invalid numbered book does not partially link shorter book"
               "See 1 John 1:14."
               (linkify "See 1 John 1:14."))
    (assert-eq "adjacent citations do not borrow trailing digit"
               (str (link "song-of-solomon" 5 1 "Sol 5:1") " " (link "john" 1 1 "John 1:1")
                    "; 1 Chronicles 11:1 " (link "john" 1 1 "John 1:1")
                    "; 5:1 " (link "john" 1 1 "John 1:1"))
               (linkify "Sol 5:1 John 1:1; 1 Chronicles 11:1 John 1:1; 5:1 John 1:1"))
    (assert-eq "lowercase and word-embedded refs left unlinked"
               "genesis 1:1; seePsa 23:1; Jobs 38:6"
               (linkify "genesis 1:1; seePsa 23:1; Jobs 38:6"))
    ;; HTML escaping around linked references
    (assert-eq "HTML escaping preserved around links without double-escaping"
               (str "&lt;tag&gt; &amp; &quot;" (link "genesis" 1 1 "Genesis 1:1")
                    "&quot; &#39;" (link "john" 1 14 "John 1:14") "&#39; &gt; 0")
               (linkify "<tag> & \"Genesis 1:1\" 'John 1:14' > 0")))

  ;; 3. Fixture rendering into a temp directory
  (let [tmp-dir (.toFile (Files/createTempDirectory "gill-test-" (into-array FileAttribute [])))
        fixture {:id "john-gill"
                 :title "John Gill's Exposition of the Entire Bible"
                 :author "John Gill (1697–1771)"
                 :license "Public Domain Mark 1.0"
                 :licenseUrl "https://creativecommons.org/publicdomain/mark/1.0/"
                 :books [{:order 1
                          :id "GEN"
                          :slug "genesis"
                          :name "Genesis"
                          :introduction "INTRODUCTION TO GENESIS\n\nFirst intro paragraph.\n\nSee Mat 1:1 and Genesis 2:1."
                          :chapters [{:number 1
                                      :verses [{:number 1 :text "Alpha <tag> & \"quote\" 'apos'.\n\nSecond paragraph.\n\nCompare Matthew 1:1 and Colossians 70."}]}
                                     {:number 2
                                      :verses []}]}
                         {:order 40
                          :id "MAT"
                          :slug "matthew"
                          :name "Matthew"
                          :introduction "Matthew intro."
                          :chapters [{:number 1
                                      :verses [{:number 1 :text "New Testament opening."}]}]}]}
        kjv-map {["genesis" 1 1] "In the beginning God created the heaven and the earth."
                 ["matthew" 1 1] "The book of the generation of Jesus Christ."}
        brenton-anchors #{"genesis-1-1"}]
    (try
      (let [stats (rc/render-commentary! fixture kjv-map brenton-anchors (.getPath tmp-dir))
            base (str (.getPath tmp-dir) "/bible/commentaries/john-gill")
            root-html (slurp (str base "/index.html"))
            book-html (slurp (str base "/genesis/index.html"))
            ch1-html (slurp (str base "/genesis/1/index.html"))
            ch2-html (slurp (str base "/genesis/2/index.html"))
            gen-v1-html (slurp (str base "/genesis/1/1/index.html"))
            mat-v1-html (slurp (str base "/matthew/1/1/index.html"))]
        (assert-eq "fixture stats counts" {:books 2 :chapters 3 :verses 2 :files 8} stats)
        (assert-true "root index has OT and NT sections"
                     (and (str/includes? root-html "Old Testament")
                          (str/includes? root-html "New Testament")
                          (str/includes? root-html "/bible/commentaries/john-gill/genesis/")
                          (str/includes? root-html "/bible/commentaries/john-gill/matthew/")))
        (assert-true "book page strips redundant INTRODUCTION TO heading and links valid intro refs"
                     (and (not (str/includes? book-html "INTRODUCTION TO GENESIS"))
                          (str/includes? book-html "<p>First intro paragraph.</p>")
                          (str/includes? book-html "<a href=\"/bible/commentaries/john-gill/matthew/1/1/\">Mat 1:1</a>")
                          (str/includes? book-html "and Genesis 2:1.</p>")
                          (str/includes? book-html "/bible/commentaries/john-gill/matthew/")))
        (assert-true "chapter 1 page links verse 1 and Brenton LXX"
                     (and (str/includes? ch1-html "/bible/commentaries/john-gill/genesis/1/1/")
                          (str/includes? ch1-html "/bible/versions/brenton/text/#genesis-1-1")))
        (assert-true "empty chapter renders notice and cross-book next link"
                     (and (str/includes? ch2-html "no separate verse-by-verse notes")
                          (str/includes? ch2-html "href=\"/bible/commentaries/john-gill/matthew/1/\"")))
        (assert-true "verse page escapes HTML, splits paragraphs, links valid refs, shows KJV banner + Brenton link"
                     (and (str/includes? gen-v1-html "Alpha &lt;tag&gt; &amp; &quot;quote&quot; &#39;apos&#39;.")
                          (str/includes? gen-v1-html "<p>Second paragraph.</p>")
                          (str/includes? gen-v1-html "<a href=\"/bible/commentaries/john-gill/matthew/1/1/\">Matthew 1:1</a>")
                          (str/includes? gen-v1-html "and Colossians 70.</p>")
                          (str/includes? gen-v1-html "In the beginning God created the heaven and the earth.")
                          (str/includes? gen-v1-html "/bible/versions/brenton/text/#genesis-1-1")
                          (str/includes? gen-v1-html "href=\"/bible/commentaries/john-gill/matthew/1/1/\"")
                          (not (str/includes? gen-v1-html "id=\"nav-prev\""))))
        (assert-true "NT verse omits Brenton link and links back across testaments"
                     (and (not (str/includes? mat-v1-html "/bible/versions/brenton/"))
                          (str/includes? mat-v1-html "href=\"/bible/commentaries/john-gill/genesis/1/1/\"")
                          (not (str/includes? mat-v1-html "id=\"nav-next\""))))
        (assert-true "root/book/chapter/verse titles live in header-title inside header"
                     (and (str/includes? root-html "<div id=\"header-title\"><h1><a id=\"title\" href=\"#title\" class=\"list-item-internal-link\">John Gill&#39;s Exposition of the Entire Bible</a></h1></div></div></header>")
                          (str/includes? book-html "<div id=\"header-title\"><h1><a id=\"title\" href=\"#title\" class=\"list-item-internal-link\">Genesis</a></h1></div></div></header>")
                          (str/includes? ch1-html "<div id=\"header-title\"><h1><a id=\"title\" href=\"#title\" class=\"list-item-internal-link\">Genesis 1</a></h1></div></div></header>")
                          (str/includes? gen-v1-html "<div id=\"header-title\"><h1><a id=\"title\" href=\"#title\" class=\"list-item-internal-link\">Genesis 1:1</a></h1><h2>John Gill&#39;s Exposition of the Entire Bible</h2></div></div></header>")))
        (assert-true "bodies are wrapped in main and page-nav follows </main> without float: right or inline #page-nav CSS"
                     (every? (fn [h]
                               (and (str/includes? h "<main tabindex=\"-1\">")
                                    (str/includes? h "</main>")
                                    (not (str/includes? h "float: right"))
                                    (let [style-start (str/index-of h "<style>")
                                          style-end (str/index-of h "</style>")]
                                      (not (str/includes? (subs h style-start style-end) "#page-nav")))))
                             [root-html book-html ch1-html ch2-html gen-v1-html mat-v1-html]))
        (assert-true "page-nav appears after </main> on pages with neighbor links"
                     (every? (fn [h]
                               (< (str/index-of h "</main>")
                                  (str/index-of h "<nav id=\"page-nav\">")))
                             [book-html ch1-html ch2-html gen-v1-html mat-v1-html])))
      (finally
        (delete-recursive! tmp-dir))))

  (println (str "Commentary tests: " @passes " passed, " @failures " failed"))
  (zero? @failures))

(let [mode (or (first *command-line-args*) "test")]
  (case mode
    "--regenerate" (System/exit 0)
    "test" (System/exit (if (run-tests) 0 1))
    (do (binding [*out* *err*]
          (println (str "Unknown mode: " mode " (expected: test | --regenerate)")))
        (System/exit 2))))
