;; Copyright (C) 2026
;;
;; Render the book, chapter and verse pages of every full-text Bible version from
;; assets/bible/data/versions/*.txt into
;; <out-dir>/bible/versions/<id>/text/<book>/<chapter>/<verse>/index.html.
;; The full Bible page above them (text/index.html) is ordinary markdown, written
;; by scripts/generate-bible.clj and rendered by scripts/render.clj.
;;
;; Run `bb scripts/render_bible.clj --help` for usage; `make render` calls it.

(ns scripts.render-bible
  (:require [clojure.string :as str]
            [scripts.lib.bible :as bible]
            [scripts.lib.html :as html])
  (:import [java.util.concurrent Executors]))

(defn- verse-slug [verse] (bible/book-slug (bible/verse-book verse)))
(defn- verse-book-name [verse] (bible/book-display-name (bible/verse-book verse)))
(defn- chapter-name [verse] (str (verse-book-name verse) " " (bible/verse-chapter verse)))
(defn- verse-name [verse] (str (chapter-name verse) ":" (bible/verse-number verse)))

(defn- link [href label]
  (str "<a href=\"" href "\">" (html/escape-html label) "</a>"))

(defn- heading
  "Same markup as the headings of the full Bible page, so its anchors work here."
  [tag id label]
  (str "<" tag "><a id=\"" id "\" href=\"#" id "\" class=\"list-item-internal-link\">"
       (html/escape-html label) "</a></" tag ">"))

(defn- verse-html
  "Same markup as a verse of the full Bible page. OPEN-HREF, if given, adds a
trailing link to the verse's own page."
  [version verse open-href]
  (let [anchor (bible/verse-anchor-id verse)
        text (bible/verse-text verse)]
    (str "<p id=\"" anchor "\"><strong><a href=\"#" anchor "\">" (bible/verse-number verse) "</a></strong> "
         (if (= "" text)
           (str "<em>" (html/escape-html (bible/omitted-verse-note version)) "</em>")
           (html/escape-html text))
         (when open-href
           (str " <a href=\"" open-href "\" aria-label=\"Open " (html/escape-html (verse-name verse)) "\">→</a>"))
         "</p>")))

(defn- link-list [links]
  (str "<ul class=\"compact-links\">" (str/join (map #(str "<li>" % "</li>") links)) "</ul>"))

(defn- jump-links [& links]
  (str "<p class=\"verse-links\">Read in: " (str/join " · " links) "</p>"))

(defn- write-page!
  "PREV and NEXT are [href label] pairs, or nil at either end of the version."
  [version out-dir url {:keys [title back-href back-label main prev next]}]
  (let [body (StringBuilder.)
        page (StringBuilder.)]
    (html/append-header! body back-href back-label title (bible/version-title version))
    (.append body "<main tabindex=\"-1\">")
    (.append body ^String main)
    (.append body "</main>")
    (html/append-nav! body (first prev) (second prev) (first next) (second next))
    (html/append-page! page (str title " - " (bible/version-title version)) (str body))
    (html/write-file! (str out-dir url "index.html") (str page))))

(defn- neighbors
  "Map each item of ITEMS (compared by KEY-FN) to its [previous next] items."
  [key-fn items]
  (into {} (map (fn [prev item next] [(key-fn item) [prev next]])
                (cons nil items)
                items
                (concat (rest items) [nil]))))

(defn- chapter-key [verse] [(verse-slug verse) (bible/verse-chapter verse)])

(defn- index-verses
  "Group VERSES into books and chapters. Every unit is represented by its first
verse in the neighbor maps, which is enough to name it and link to it."
  [verses]
  (let [books (mapv vec (partition-by verse-slug verses))
        chapters (mapv vec (partition-by chapter-key verses))]
    {:books books
     :chapter-count (count chapters)
     :book-neighbors (neighbors verse-slug (map first books))
     :chapter-neighbors (neighbors chapter-key (map first chapters))
     :verse-neighbors (neighbors bible/verse-anchor-id verses)}))

(defn- render-verse! [version out-dir verse-neighbors verse]
  (let [slug (verse-slug verse)
        chapter (bible/verse-chapter verse)
        anchor (str "#" (bible/verse-anchor-id verse))
        url #(bible/text-url version (verse-slug %) (bible/verse-chapter %) (bible/verse-number %))
        [prev next] (verse-neighbors (bible/verse-anchor-id verse))
        chapter-url (bible/text-url version slug chapter)]
    (write-page! version out-dir (url verse)
                 {:title (verse-name verse)
                  :back-href chapter-url
                  :back-label (str slug " " chapter)
                  :main (str (verse-html version verse nil)
                             (jump-links (link (str chapter-url anchor) (chapter-name verse))
                                         (link (str (bible/text-url version slug) anchor) (verse-book-name verse))
                                         (link (str (bible/text-url version) anchor) "Full Bible")))
                  :prev (when prev [(url prev) (verse-name prev)])
                  :next (when next [(url next) (verse-name next)])})))

(defn- chapter-body [version chapter-verses]
  (str/join (map #(verse-html version % (bible/text-url version (verse-slug %) (bible/verse-chapter %)
                                                        (bible/verse-number %)))
                 chapter-verses)))

(defn- render-chapter! [version out-dir chapter-neighbors chapter-verses body]
  (let [verse (first chapter-verses)
        slug (verse-slug verse)
        chapter (bible/verse-chapter verse)
        anchor (str slug "-" chapter)
        url #(bible/text-url version (verse-slug %) (bible/verse-chapter %))
        [prev next] (chapter-neighbors (chapter-key verse))
        book-url (bible/text-url version slug)]
    (write-page! version out-dir (url verse)
                 {:title (chapter-name verse)
                  :back-href book-url
                  :back-label slug
                  :main (str (jump-links (link (str book-url "#" anchor) (verse-book-name verse))
                                         (link (str (bible/text-url version) "#" anchor) "Full Bible"))
                             (link-list (map #(link (str (url verse) (bible/verse-number %) "/")
                                                    (str (bible/verse-number %)))
                                             chapter-verses))
                             (heading "h3" anchor (chapter-name verse))
                             body)
                  :prev (when prev [(url prev) (chapter-name prev)])
                  :next (when next [(url next) (chapter-name next)])})))

(defn- render-book!
  "Render BOOK-VERSES' verse and chapter pages, then the book page."
  [version out-dir {:keys [book-neighbors chapter-neighbors verse-neighbors]} book-verses]
  (let [verse (first book-verses)
        slug (verse-slug verse)
        url #(bible/text-url version (verse-slug %))
        [prev next] (book-neighbors slug)
        chapters (mapv (fn [chapter-verses] [chapter-verses (chapter-body version chapter-verses)])
                       (partition-by bible/verse-chapter book-verses))]
    (doseq [v book-verses] (render-verse! version out-dir verse-neighbors v))
    (doseq [[chapter-verses body] chapters]
      (render-chapter! version out-dir chapter-neighbors chapter-verses body))
    (write-page! version out-dir (url verse)
                 {:title (verse-book-name verse)
                  :back-href (bible/text-url version)
                  :back-label "text"
                  :main (str (jump-links (link (str (bible/text-url version) "#" slug) "Full Bible"))
                             (link-list (map (fn [[[v]]]
                                               (link (bible/text-url version slug (bible/verse-chapter v))
                                                     (str (bible/verse-chapter v))))
                                             chapters))
                             (heading "h2" slug (verse-book-name verse))
                             (str/join (map (fn [[[v] body]]
                                              (str (heading "h3" (str slug "-" (bible/verse-chapter v)) (chapter-name v))
                                                   body))
                                            chapters)))
                  :prev (when prev [(url prev) (verse-book-name prev)])
                  :next (when next [(url next) (verse-book-name next)])})))

(defn render-version!
  "Render the book, chapter and verse pages of VERSION from VERSES under OUT-DIR.
The first book is rendered last, and its own page last of all, so an interrupted
run never looks up to date. Returns {:books n :chapters n :verses n :files n}."
  [version verses out-dir]
  (let [{:keys [books chapter-count] :as index} (index-verses verses)
        pool (Executors/newFixedThreadPool (.availableProcessors (Runtime/getRuntime)))]
    (try
      (let [futures (mapv (fn [book-verses]
                            (.submit pool ^Callable (fn [] (render-book! version out-dir index book-verses))))
                          (rest books))]
        (doseq [fut futures] (.get fut)))
      (render-book! version out-dir index (first books))
      (finally
        (.shutdown pool)))
    {:books (count books)
     :chapters chapter-count
     :verses (count verses)
     :files (+ (count books) chapter-count (count verses))}))

(def ^:private usage
  "Usage: bb scripts/render_bible.clj [--force] [--out-dir DIR]

Renders the book, chapter and verse pages of every full-text Bible version in
assets/bible/data/versions/ under DIR/bible/versions/<id>/text/ (DIR defaults to
wwwroot). The full Bible pages come from `make bible` and scripts/render.clj.

  --force        regenerate even when the pages are newer than their inputs
  --out-dir DIR  write pages under DIR instead of wwwroot
  -h, --help     show this help")

(defn- parse-args [args]
  (loop [[a & more] args opts {:out-dir "wwwroot" :force false}]
    (cond
      (nil? a) opts
      (#{"-h" "--help"} a) (assoc opts :help true)
      (= "--force" a) (recur more (assoc opts :force true))
      (= "--out-dir" a) (if (first more)
                          (recur (rest more) (assoc opts :out-dir (first more)))
                          (assoc opts :error "--out-dir needs a directory"))
      :else (assoc opts :error (str "unknown option " a)))))

(defn- sentinel-path
  "The page render-version! writes last: the first book's."
  [version out-dir]
  (str out-dir (bible/text-url version (bible/book-slug (first bible/bible-books))) "index.html"))

(defn -main [& args]
  (let [{:keys [help error force out-dir]} (parse-args args)]
    (when help (println usage) (System/exit 0))
    (when error
      (binding [*out* *err*]
        (println (str "render-bible: " error))
        (println "Run `bb scripts/render_bible.clj --help` for usage."))
      (System/exit 2))
    (doseq [version bible/bible-versions
            :let [id (bible/version-id version)]]
      (if (and (not force)
               (html/up-to-date? (sentinel-path version out-dir)
                                 [(bible/version-source-path version)
                                  "scripts/lib/bible.clj"
                                  "scripts/lib/html.clj"
                                  "scripts/render_bible.clj"]))
        (println (str "BIBLE: " id " up to date, skipping"))
        (let [t0 (System/nanoTime)
              [_ verses] (bible/parse-bible-file version)
              stats (render-version! version verses out-dir)]
          (println (format "BIBLE: %s wrote %d pages (%d books, %d chapters, %d verses) in %.2fs"
                           id (:files stats) (:books stats) (:chapters stats) (:verses stats)
                           (/ (- (System/nanoTime) t0) 1e9))))))))

(when (= *file* (System/getProperty "babashka.file"))
  (apply -main *command-line-args*))
