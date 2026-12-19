;; Render structured Bible commentaries from assets/bible/data/commentaries/*.json.gz
;; into static HTML pages under <out-dir>/bible/commentaries/<id>/<book>/<chapter>/<verse>/.
;;
;; Run `bb scripts/render_commentaries.clj --help` for usage; `make render` calls it.

(ns scripts.render-commentaries
  (:require [cheshire.core :as json]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [scripts.lib.bible :as bible]
            [scripts.lib.html :as html])
  (:import [java.io BufferedReader InputStreamReader]
           [java.util.concurrent Executors]
           [java.util.zip GZIPInputStream]))

(def ^:private default-source "assets/bible/data/commentaries/john-gill.json.gz")
(def ^:private default-out-dir "wwwroot")

(def ^:private nav-js
  "<script>document.addEventListener('keydown',function(e){if(e.altKey||e.ctrlKey||e.metaKey)return;if(e.key==='ArrowLeft'){var a=document.getElementById('nav-prev');if(a)a.click();}if(e.key==='ArrowRight'){var a=document.getElementById('nav-next');if(a)a.click();}});</script>")

(def ^:private inline-nav-style
  "<style>.compact-links{list-style:none;padding:0;display:flex;flex-wrap:wrap;gap:0.4rem 0.65rem;margin:0.5rem 0 1rem;}.compact-links li{margin:0;}.verse-text{border-left:3px solid var(--link-color-start);margin:1rem 0;padding:0.25rem 0 0.25rem 1rem;}.verse-links{font-size:0.85em;margin-top:0.25rem;}</style>")

(defn- escape-html [^String s]
  (-> (or s "")
      (str/replace "&" "&amp;")
      (str/replace "<" "&lt;")
      (str/replace ">" "&gt;")
      (str/replace "\"" "&quot;")
      (str/replace "'" "&#39;")))

(defn- split-paragraphs [^String s]
  (when (and s (not (str/blank? s)))
    (->> (str/split s #"\r?\n\s*\r?\n")
         (map #(str/trim (str/replace % #"\r?\n" " ")))
         (remove str/blank?)
         vec)))

(defn- strip-redundant-intro-heading [paras]
  (if (and (seq paras)
           (re-matches #"(?i)^introduction\s+to\s+.*" (first paras)))
    (subvec (vec paras) 1)
    paras))

(defn- preview-snippet [^String s max-len]
  (let [flat (str/trim (str/replace (or s "") #"\s+" " "))]
    (if (<= (count flat) max-len)
      flat
      (let [cut (subs flat 0 max-len)
            sp (str/last-index-of cut " ")]
        (str (str/trimr (if (and sp (> sp (quot max-len 2)))
                          (subs cut 0 sp)
                          cut))
             "…")))))

(defn- append-page! [^StringBuilder sb ^String title ^String body]
  (.setLength sb 0)
  (.append sb "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\" />")
  (.append sb "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\" />")
  (.append sb "<link rel=\"icon\" type=\"image/x-icon\" href=\"/shared/favicons/favicon.ico\" />")
  (.append sb "<link rel=\"stylesheet\" href=\"/shared/styles/openword-theme.css\" />")
  (.append sb "<link rel=\"stylesheet\" href=\"/bible/styles/main.css\" />")
  (.append sb inline-nav-style)
  (.append sb "<title>")
  (.append sb (escape-html title))
  (.append sb "</title></head><body>")
  (.append sb body)
  (.append sb html/focus-main-js)
  (.append sb "</body></html>"))

(defn- append-header!
  ([^StringBuilder sb ^String href ^String label ^String title]
   (append-header! sb href label title nil))
  ([^StringBuilder sb ^String href ^String label ^String title subtitle]
   (.append sb "<header><div id=\"header\"><span id=\"header-back\"><a id=\"header-back-link\" href=\"")
   (.append sb href)
   (.append sb "\">↤ <code>")
   (.append sb (escape-html label))
   (.append sb "</code></a></span><div id=\"header-title\"><h1><a id=\"title\" href=\"#title\" class=\"list-item-internal-link\">")
   (.append sb (escape-html title))
   (.append sb "</a></h1>")
   (when subtitle
     (.append sb "<h2>")
     (.append sb (escape-html subtitle))
     (.append sb "</h2>"))
   (.append sb "</div></div></header>")))

(defn- append-nav! [^StringBuilder sb prev-href prev-label next-href next-label]
  (when (or prev-href next-href)
    (.append sb "<nav id=\"page-nav\">")
    (when prev-href
      (let [esc (escape-html prev-label)]
        (.append sb "<a id=\"nav-prev\" href=\"")
        (.append sb prev-href)
        (.append sb "\" title=\"")
        (.append sb esc)
        (.append sb "\"><span class=\"nav-arrow\" aria-hidden=\"true\">←</span><span class=\"nav-label\">")
        (.append sb esc)
        (.append sb "</span></a>")))
    (when next-href
      (let [esc (escape-html next-label)]
        (.append sb "<a id=\"nav-next\" href=\"")
        (.append sb next-href)
        (.append sb "\" title=\"")
        (.append sb esc)
        (.append sb "\"><span class=\"nav-label\">")
        (.append sb esc)
        (.append sb "</span><span class=\"nav-arrow\" aria-hidden=\"true\">→</span></a>")))
    (.append sb "</nav>")
    (.append sb nav-js)))

(defn- append-paragraphs! [^StringBuilder sb paras]
  (doseq [p paras]
    (.append sb "<p>")
    (.append sb (escape-html p))
    (.append sb "</p>")))

(defn- write-file! [path ^String content]
  (let [f (io/file path)]
    (.mkdirs (.getParentFile f))
    (spit f content)))

(defn- anchor-for [slug ch v]
  (str slug "-" ch "-" v))

(defn- render-book-pages!
  [base-dir base-url commentary-id short-title full-title
   book-entry prev-book next-book kjv-map brenton-anchors]
  (let [{:keys [slug name introduction chapters]} book-entry
        book-dir (str base-dir "/" slug)
        sb (StringBuilder.)
        body (StringBuilder.)
        ch-vec (vec chapters)]
    ;; Book index
    (.setLength body 0)
    (append-header! body (str base-url "/") commentary-id name)
    (.append body "<main tabindex=\"-1\">")
    (.append body "<h2><a id=\"chapters\" href=\"#chapters\" class=\"list-item-internal-link\">Chapters</a></h2>")
    (.append body "<ul class=\"compact-links\">")
    (doseq [{ch-num :number} ch-vec]
      (.append body "<li><a href=\"")
      (.append body (str base-url "/" slug "/" ch-num "/"))
      (.append body "\">")
      (.append body ch-num)
      (.append body "</a></li>"))
    (.append body "</ul>")
    (let [intro-paras (strip-redundant-intro-heading (split-paragraphs introduction))]
      (when (seq intro-paras)
        (.append body "<h2><a id=\"introduction\" href=\"#introduction\" class=\"list-item-internal-link\">Introduction</a></h2>")
        (append-paragraphs! body intro-paras)))
    (.append body "</main>")
    (append-nav! body
                 (when prev-book (str base-url "/" (:slug prev-book) "/"))
                 (when prev-book (:name prev-book))
                 (when next-book (str base-url "/" (:slug next-book) "/"))
                 (when next-book (:name next-book)))
    (append-page! sb (str name " - " short-title) (str body))
    (write-file! (str book-dir "/index.html") (str sb))

    ;; Chapters and verses
    (let [ch-count (count ch-vec)]
      (dotimes [ci ch-count]
        (let [{ch-num :number verses :verses} (ch-vec ci)
              prev-ch (when (pos? ci)
                        {:book-slug slug :book-name name :number (:number (ch-vec (dec ci)))})
              prev-ch (or prev-ch
                          (when-let [pb (and prev-book (last (:chapters prev-book)))]
                            {:book-slug (:slug prev-book) :book-name (:name prev-book) :number (:number pb)}))
              next-ch (when (< ci (dec ch-count))
                        {:book-slug slug :book-name name :number (:number (ch-vec (inc ci)))})
              next-ch (or next-ch
                          (when-let [nb (and next-book (first (:chapters next-book)))]
                            {:book-slug (:slug next-book) :book-name (:name next-book) :number (:number nb)}))
              ch-dir (str book-dir "/" ch-num)
              ch-anchor (anchor-for slug ch-num 1)
              verses-vec (vec verses)]
          ;; Chapter index
          (.setLength body 0)
          (append-header! body (str base-url "/" slug "/") slug (str name " " ch-num))
          (.append body "<main tabindex=\"-1\">")
          (.append body "<p class=\"verse-links\">Read chapter: ")
          (.append body (str "<a href=\"/bible/versions/bsb/text/#" ch-anchor "\">BSB</a> · "
                             "<a href=\"/bible/versions/kjv/text/#" ch-anchor "\">KJV</a>"))
          (when (contains? brenton-anchors ch-anchor)
            (.append body (str " · <a href=\"/bible/versions/brenton/text/#" ch-anchor "\">Brenton LXX</a>")))
          (.append body "</p>")
          (if (seq verses-vec)
            (do
              (.append body "<ul class=\"compact-links\">")
              (doseq [{v-num :number} verses-vec]
                (.append body "<li><a href=\"")
                (.append body (str base-url "/" slug "/" ch-num "/" v-num "/"))
                (.append body "\">")
                (.append body v-num)
                (.append body "</a></li>"))
              (.append body "</ul>")
              (.append body "<ul>")
              (doseq [{v-num :number v-text :text} verses-vec]
                (.append body "<li><a href=\"")
                (.append body (str base-url "/" slug "/" ch-num "/" v-num "/"))
                (.append body "\">Verse ")
                (.append body v-num)
                (.append body "</a> — ")
                (.append body (escape-html (preview-snippet v-text 120)))
                (.append body "</li>"))
              (.append body "</ul>"))
            (.append body "<p><em>John Gill provides no separate verse-by-verse notes for this chapter (parallel passages are covered in 2 Samuel).</em></p>"))
          (.append body "</main>")
          (append-nav! body
                       (when prev-ch (str base-url "/" (:book-slug prev-ch) "/" (:number prev-ch) "/"))
                       (when prev-ch (str (:book-name prev-ch) " " (:number prev-ch)))
                       (when next-ch (str base-url "/" (:book-slug next-ch) "/" (:number next-ch) "/"))
                       (when next-ch (str (:book-name next-ch) " " (:number next-ch))))
          (append-page! sb (str name " " ch-num " - " short-title) (str body))
          (write-file! (str ch-dir "/index.html") (str sb))

          ;; Individual verse pages
          (let [v-count (count verses-vec)]
            (dotimes [vi v-count]
              (let [{v-num :number v-text :text} (verses-vec vi)
                    ;; Look up prev/next verse across chapter/book boundaries via flat metadata attached by caller
                    v-entry (verses-vec vi)
                    prev-v (:_prev v-entry)
                    next-v (:_next v-entry)
                    v-anchor (anchor-for slug ch-num v-num)
                    kjv-line (get kjv-map [slug (long ch-num) (long v-num)])]
                (.setLength body 0)
                (append-header! body (str base-url "/" slug "/" ch-num "/") (str slug " " ch-num) (str name " " ch-num ":" v-num) full-title)
                (.append body "<main tabindex=\"-1\">")
                (when kjv-line
                  (.append body "<blockquote class=\"verse-text\"><p>")
                  (.append body (escape-html kjv-line))
                  (.append body "</p><p class=\"verse-links\">")
                  (.append body (str "<a href=\"/bible/versions/kjv/text/#" v-anchor "\">KJV</a> · "
                                     "<a href=\"/bible/versions/bsb/text/#" v-anchor "\">BSB</a>"))
                  (when (contains? brenton-anchors v-anchor)
                    (.append body (str " · <a href=\"/bible/versions/brenton/text/#" v-anchor "\">Brenton LXX</a>")))
                  (.append body "</p></blockquote>"))
                (append-paragraphs! body (split-paragraphs v-text))
                (.append body "</main>")
                (append-nav! body
                             (when prev-v (str base-url "/" (:slug prev-v) "/" (:ch prev-v) "/" (:v prev-v) "/"))
                             (when prev-v (str (:name prev-v) " " (:ch prev-v) ":" (:v prev-v)))
                             (when next-v (str base-url "/" (:slug next-v) "/" (:ch next-v) "/" (:v next-v) "/"))
                             (when next-v (str (:name next-v) " " (:ch next-v) ":" (:v next-v))))
                (append-page! sb (str name " " ch-num ":" v-num " - " short-title) (str body))
                (write-file! (str ch-dir "/" v-num "/index.html") (str sb))))))))))

(defn- annotate-verse-neighbors
  "Attach :_prev and :_next cross-chapter / cross-book pointers to every verse."
  [books]
  (let [flat (vec (for [b books
                        ch (:chapters b)
                        v (:verses ch)]
                    {:slug (:slug b) :name (:name b) :ch (:number ch) :v (:number v)}))
        n (count flat)
        idx (atom 0)]
    (mapv (fn [b]
            (update b :chapters
                    (fn [chs]
                      (mapv (fn [ch]
                              (update ch :verses
                                      (fn [vs]
                                        (mapv (fn [v]
                                                (let [i @idx]
                                                  (swap! idx inc)
                                                  (assoc v
                                                         :_prev (when (pos? i) (flat (dec i)))
                                                         :_next (when (< i (dec n)) (flat (inc i))))))
                                              vs))))
                            chs))))
          books)))

(defn render-commentary!
  "Render COMMENTARY-DATA into static HTML pages under OUT-DIR/bible/commentaries/<id>/.
Writes index.html last so an interrupted run never appears up to date.
Returns {:books n :chapters n :verses n :files n}."
  [commentary-data kjv-map brenton-anchors out-dir]
  (let [commentary-id (:id commentary-data)
        full-title (:title commentary-data)
        short-title "John Gill's Exposition"
        base-url (str "/bible/commentaries/" commentary-id)
        base-dir (str out-dir "/bible/commentaries/" commentary-id)
        books (annotate-verse-neighbors (:books commentary-data))
        book-count (count books)
        pool (Executors/newFixedThreadPool (.availableProcessors (Runtime/getRuntime)))]
    (try
      (let [futures (mapv (fn [bi]
                            (let [book (books bi)
                                  prev-book (when (pos? bi) (books (dec bi)))
                                  next-book (when (< bi (dec book-count)) (books (inc bi)))]
                              (.submit pool ^Callable
                                       (fn []
                                         (render-book-pages! base-dir base-url commentary-id
                                                             short-title full-title
                                                             book prev-book next-book
                                                             kjv-map brenton-anchors)))))
                          (range book-count))]
        (doseq [fut futures] (.get fut)))
      (finally
        (.shutdown pool)))

    ;; Write root index LAST so staleness check is safe against interrupted runs.
    (let [sb (StringBuilder.)
          body (StringBuilder.)
          ot (filter #(<= (:order %) 39) books)
          nt (filter #(> (:order %) 39) books)
          author (or (:author commentary-data) "")
          license (or (:license commentary-data) "Public Domain")
          license-url (:licenseUrl commentary-data)]
      (append-header! body "/bible/commentaries/" "commentaries" full-title)
      (.append body "<main tabindex=\"-1\">")
      (.append body "<p>")
      (.append body (escape-html author))
      (.append body " — ")
      (if license-url
        (.append body (str "<a href=\"" (escape-html license-url) "\">" (escape-html license) "</a>"))
        (.append body (escape-html license)))
      (.append body (str " · <a href=\"/assets/bible/data/commentaries/" commentary-id ".json.gz\">Download source JSON (gzip)</a>"))
      (.append body "</p>")
      (when (seq ot)
        (.append body "<h2><a id=\"old-testament\" href=\"#old-testament\" class=\"list-item-internal-link\">Old Testament</a></h2><ul>")
        (doseq [b ot]
          (.append body (str "<li><a href=\"" base-url "/" (:slug b) "/\">" (escape-html (:name b)) "</a></li>")))
        (.append body "</ul>"))
      (when (seq nt)
        (.append body "<h2><a id=\"new-testament\" href=\"#new-testament\" class=\"list-item-internal-link\">New Testament</a></h2><ul>")
        (doseq [b nt]
          (.append body (str "<li><a href=\"" base-url "/" (:slug b) "/\">" (escape-html (:name b)) "</a></li>")))
        (.append body "</ul>"))
      (.append body "</main>")
      (append-page! sb full-title (str body))
      (write-file! (str base-dir "/index.html") (str sb)))

    (let [ch-total (reduce + (map #(count (:chapters %)) books))
          v-total (reduce + (for [b books ch (:chapters b)] (count (:verses ch))))]
      {:books book-count
       :chapters ch-total
       :verses v-total
       :files (+ 1 book-count ch-total v-total)})))

(defn load-commentary-gz [path]
  (with-open [in (-> (io/input-stream path)
                     GZIPInputStream.
                     (InputStreamReader. "UTF-8")
                     BufferedReader.)]
    (json/parse-stream in true)))

(defn load-kjv-map []
  (let [[_ verses] (bible/parse-bible-file (bible/version-by-id "kjv"))]
    (into {}
          (map (fn [v]
                 [[(bible/book-slug (bible/verse-book v))
                   (long (bible/verse-chapter v))
                   (long (bible/verse-number v))]
                  (bible/verse-text v)]))
          verses)))

(defn load-brenton-anchors []
  (if-let [ver (bible/version-by-id "brenton")]
    (let [[_ verses] (bible/parse-bible-file ver)]
      (into #{} (map bible/verse-anchor-id) verses))
    #{}))

(defn- up-to-date? [target-path input-paths]
  (let [target (io/file target-path)]
    (and (.exists target)
         (let [target-mtime (.lastModified target)]
           (every? #(let [f (io/file %)]
                      (and (.exists f) (<= (.lastModified f) target-mtime)))
                   input-paths)))))

(def ^:private usage
  "Usage: bb scripts/render_commentaries.clj [--force] [--out-dir DIR]

Renders assets/bible/data/commentaries/john-gill.json.gz into static HTML pages
under DIR/bible/commentaries/john-gill/ (DIR defaults to wwwroot).

  --force        regenerate even when index.html is newer than its inputs
  --out-dir DIR  write pages under DIR instead of wwwroot
  -h, --help     show this help")

(defn- parse-args [args]
  (loop [[a & more] args opts {:out-dir default-out-dir :force false}]
    (cond
      (nil? a) opts
      (#{"-h" "--help"} a) (assoc opts :help true)
      (= "--force" a) (recur more (assoc opts :force true))
      (= "--out-dir" a) (if (first more)
                          (recur (rest more) (assoc opts :out-dir (first more)))
                          (assoc opts :error "--out-dir needs a directory"))
      :else (assoc opts :error (str "unknown option " a)))))

(defn -main [& args]
  (let [{:keys [help error force out-dir]} (parse-args args)]
    (when help (println usage) (System/exit 0))
    (when error
      (binding [*out* *err*] (println (str "render-commentaries: " error)))
      (System/exit 2))
    (let [root-index (str out-dir "/bible/commentaries/john-gill/index.html")
          inputs [default-source
                  "assets/bible/data/versions/kjv.txt"
                  "assets/bible/data/versions/brenton.txt"
                  "scripts/render_commentaries.clj"]]
      (if (and (not force) (up-to-date? root-index inputs))
        (println "COMMENTARY: john-gill up to date, skipping")
        (let [t0 (System/nanoTime)
              data (load-commentary-gz default-source)
              kjv-map (load-kjv-map)
              brenton-anchors (load-brenton-anchors)
              stats (render-commentary! data kjv-map brenton-anchors out-dir)
              elapsed (/ (- (System/nanoTime) t0) 1e9)]
          (println (format "COMMENTARY: john-gill wrote %d pages (%d books, %d chapters, %d verses) in %.2fs"
                           (:files stats) (:books stats) (:chapters stats) (:verses stats) elapsed)))))))

(when (= *file* (System/getProperty "babashka.file"))
  (apply -main *command-line-args*))
