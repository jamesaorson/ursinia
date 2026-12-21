;; Copyright (C) 2026
;;
;; Unit tests for the book, chapter and verse pages of the full-text Bibles.
;;
;; Usage (from the repo root):
;;   bb scripts/lib/test/bible-pages/test.clj
;;   bb scripts/lib/test/bible-pages/test.clj --regenerate

(ns scripts.lib.test.bible-pages.test
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [scripts.lib.bible :as bible]
            [scripts.render-bible :as rb])
  (:import [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]))

(def ^:private failures (atom 0))
(def ^:private passes (atom 0))

(defn- assert-eq [label expected actual]
  (if (= expected actual)
    (do (swap! passes inc)
        (println (str "PASS " label)))
    (do (swap! failures inc)
        (println (str "FAIL " label "\n  expected: " (pr-str expected) "\n  actual:   " (pr-str actual))))))

(defn- assert-contains [label page & needles]
  (assert-eq label [] (vec (remove #(str/includes? page %) needles))))

(defn- delete-recursive! [^java.io.File f]
  (when (.isDirectory f)
    (doseq [c (.listFiles f)] (delete-recursive! c)))
  (.delete f))

(defn- with-temp-dir [f]
  (let [dir (.toFile (Files/createTempDirectory "bible-pages-test" (into-array FileAttribute [])))]
    (try (f (.getPath dir))
         (finally (delete-recursive! dir)))))

(defn- nav-href [page id]
  (second (re-find (re-pattern (str "<a id=\"" id "\" href=\"([^\"]*)\"")) page)))

(defn- nav [page] [(nav-href page "nav-prev") (nav-href page "nav-next")])

(defn- back-href [page] (nav-href page "header-back-link"))

(defn- ids [page] (map second (re-seq #" id=\"([^\"]*)\"" page)))

(defn- fixture-verses
  "Verses of VERSION's real source whose \"slug-chapter\" is in CHAPTERS."
  [version chapters]
  (filterv #(contains? chapters (str (bible/book-slug (bible/verse-book %)) "-" (bible/verse-chapter %)))
           (second (bible/parse-bible-file version))))

(defn- check-shell
  "Every page needs the sticky shell, unique ids, and links only to pages that
exist in OUT-DIR (or to the full text, which render.clj writes)."
  [out-dir version]
  (let [root (bible/text-url version)
        files (filter #(.isFile %) (file-seq (io/file out-dir)))
        problems (for [f files
                       :let [page (slurp f)
                             all-ids (ids page)
                             hrefs (map second (re-seq #"<a [^>]*href=\"([^\"]*)\"" page))
                             broken (for [href hrefs
                                          :let [[path anchor] (str/split href #"#" 2)
                                                target (cond (= "" path) page
                                                             (= root path) nil
                                                             :else (let [t (io/file (str out-dir path "index.html"))]
                                                                     (if (.exists t) (slurp t) "")))]
                                          :when (and target
                                                     (or (= "" target)
                                                         (and anchor (not (str/includes? target (str " id=\"" anchor "\""))))))]
                                      href)]
                       :when (or (seq broken)
                                 (not (apply distinct? all-ids))
                                 (not (re-find #"(?s)<body><header><div id=\"header\">.*</div></header><main tabindex=\"-1\">.*</main><nav id=\"page-nav\">.*</nav><script>.*ArrowLeft.*querySelector\('main'\)" page)))]
                   [(.getPath f) broken])]
    (assert-eq (str (bible/version-id version) ": shell, unique ids and working links on every page")
               [] (vec (take 5 problems)))))

(defn- run-tests []
  ;; Genesis 1-2, 50 and Exodus 1 stand in for the whole: consecutive chapters
  ;; plus a book boundary.
  (let [bsb (bible/version-by-id "bsb")
        verses (fixture-verses bsb #{"genesis-1" "genesis-2" "genesis-50" "exodus-1" "matthew-17"})]
    (with-temp-dir
      (fn [dir]
        (let [stats (rb/render-version! bsb verses dir)
              page (fn [path] (slurp (str dir "/bible/versions/bsb/text/" path "index.html")))
              url #(str "/bible/versions/bsb/text/" %)
              book (page "genesis/")
              chapter (page "genesis/1/")
              verse (page "genesis/1/31/")]
          (assert-eq "counts" {:books 3 :chapters 5 :verses (count verses) :files (+ 3 5 (count verses))} stats)
          (assert-eq "full Bible page is left to render.clj"
                     false (.exists (io/file (str dir "/bible/versions/bsb/text/index.html"))))

          (assert-contains "book view keeps book, chapter and verse anchors" book
                           "<a id=\"genesis\" href=\"#genesis\""
                           "<a id=\"genesis-1\" href=\"#genesis-1\""
                           "<a id=\"genesis-50\" href=\"#genesis-50\""
                           "<p id=\"genesis-1-1\"><strong><a href=\"#genesis-1-1\">1</a></strong> In the beginning God")
          (assert-contains "chapter view keeps chapter and verse anchors" chapter
                           "<a id=\"genesis-1\" href=\"#genesis-1\""
                           "<p id=\"genesis-1-31\"><strong><a href=\"#genesis-1-31\">31</a></strong> ")
          (assert-contains "verse view keeps the verse anchor" verse
                           "<title>Genesis 1:31 - Berean Standard Bible</title>"
                           "<p id=\"genesis-1-31\"><strong><a href=\"#genesis-1-31\">31</a></strong> ")

          (assert-contains "book view links to other views" book
                           (str "href=\"" (url "#genesis") "\"")
                           (str "href=\"" (url "genesis/1/") "\"")
                           (str "href=\"" (url "genesis/1/1/") "\""))
          (assert-contains "chapter view links to other views" chapter
                           (str "href=\"" (url "#genesis-1") "\"")
                           (str "href=\"" (url "genesis/#genesis-1") "\"")
                           (str "href=\"" (url "genesis/1/31/") "\""))
          (assert-contains "verse view links to other views" verse
                           (str "href=\"" (url "#genesis-1-31") "\"")
                           (str "href=\"" (url "genesis/#genesis-1-31") "\"")
                           (str "href=\"" (url "genesis/1/#genesis-1-31") "\""))
          (assert-eq "header backlinks step up one level"
                     [(url "") (url "genesis/") (url "genesis/1/")]
                     (map back-href [book chapter verse]))

          (assert-eq "first book" [nil (url "exodus/")] (nav book))
          (assert-eq "last book" [(url "exodus/") nil] (nav (page "matthew/")))
          (assert-eq "first chapter" [nil (url "genesis/2/")] (nav chapter))
          (assert-eq "chapter across books" [(url "genesis/50/") (url "matthew/17/")] (nav (page "exodus/1/")))
          (assert-eq "first verse" [nil (url "genesis/1/2/")] (nav (page "genesis/1/1/")))
          (assert-eq "verse across chapters" [(url "genesis/1/30/") (url "genesis/2/1/")] (nav verse))
          (assert-eq "verse across books, forward" [(url "genesis/50/25/") (url "exodus/1/1/")]
                     (nav (page "genesis/50/26/")))
          (assert-eq "verse across books, back" (url "genesis/50/26/")
                     (first (nav (page "exodus/1/1/"))))
          (assert-eq "last verse" [(url "matthew/17/26/") nil] (nav (page "matthew/17/27/")))

          (doseq [path ["matthew/" "matthew/17/" "matthew/17/21/"]]
            (assert-contains (str "omitted verse note on " path) (page path)
                             "<p id=\"matthew-17-21\"><strong><a href=\"#matthew-17-21\">21</a></strong> <em>Not found in the earliest manuscripts.</em>"))
          (assert-eq "omitted verse keeps its place" [(url "matthew/17/20/") (url "matthew/17/22/")]
                     (nav (page "matthew/17/21/")))
          (check-shell dir bsb)))))

  (let [brenton (bible/version-by-id "brenton")
        verses (fixture-verses brenton #{"1-kings-2" "proverbs-30" "proverbs-31" "ezra-11" "psalm-151"
                                         "esther-1" "prayer-of-manasseh-1"})]
    (with-temp-dir
      (fn [dir]
        (rb/render-version! brenton verses dir)
        (let [page (fn [path] (slurp (str dir "/bible/versions/brenton/text/" path "index.html")))
              url #(str "/bible/versions/brenton/text/" %)]
          (assert-eq "lettered verse nav" [(url "1-kings/2/35/") (url "1-kings/2/35b/")] (nav (page "1-kings/2/35a/")))
          (assert-eq "into lettered verses" (url "1-kings/2/35a/") (second (nav (page "1-kings/2/35/"))))
          (assert-contains "lettered verse anchor" (page "1-kings/2/35a/")
                           "<p id=\"1-kings-2-35a\"><strong><a href=\"#1-kings-2-35a\">35a</a></strong> ")
          (doseq [path ["proverbs/" "proverbs/30/" "proverbs/30/1/"]]
            (assert-contains (str "Proverbs 30 note on " path) (page path)
                             "<em>Not placed at this location in the Septuagint; see chapter 24.</em>"))
          (assert-eq "Septuagint book order" [(url "proverbs/") (url "prayer-of-manasseh/")] (nav (page "esther/")))
          (doseq [path ["ezra/11/1/" "psalm/151/1/" "esther/1/1b/" "prayer-of-manasseh/1/1/"]]
            (assert-contains (str "renders " path) (page path) "<main tabindex=\"-1\">"))
          (check-shell dir brenton)))))

  (with-temp-dir
    (fn [dir]
      (let [kjv (bible/version-by-id "kjv")
            verse (bible/make-verse (bible/book-by-display-name "Jude") 1 1 "a < b & \"c\" <script>")]
        (rb/render-version! kjv [verse] dir)
        (doseq [path ["jude/" "jude/1/" "jude/1/1/"]
                :let [page (slurp (str dir "/bible/versions/kjv/text/" path "index.html"))]]
          (assert-contains (str "escapes verse text on " path) page
                           "a &lt; b &amp; &quot;c&quot; &lt;script&gt;")
          (assert-eq (str "no nav for a lone page " path) false (str/includes? page "id=\"page-nav\""))))))

  ;; The committed full Bible pages come from generate-bible.clj.
  (doseq [version bible/bible-versions
          :let [lines (set (str/split-lines (slurp (bible/version-output-path version))))
                url (bible/text-url version)]]
    (assert-eq (str (bible/version-id version) ": full Bible view links to book and chapter views")
               true
               (every? lines ["## Genesis" "### Genesis 1"
                              (str "[Open Genesis on its own page](" url "genesis/)")
                              (str "[Open Genesis 1 on its own page](" url "genesis/1/)")])))

  (println (str "Bible page tests: " @passes " passed, " @failures " failed"))
  (zero? @failures))

(let [mode (or (first *command-line-args*) "test")]
  (case mode
    "--regenerate" (System/exit 0)
    "test" (System/exit (if (run-tests) 0 1))
    (do (binding [*out* *err*]
          (println (str "Unknown mode: " mode " (expected: test | --regenerate)")))
        (System/exit 2))))
