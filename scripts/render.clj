;; Render the site: every templates/**/*.md page and templates/**/*.html.clj
;; template becomes wwwroot/**/*.html, all in one bb process (loading the
;; renderer through SCI once instead of once per page).
;;
;; Run `bb scripts/render.clj --help` for usage; `make render` calls it.

(ns scripts.render
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [hiccup2.core :as h]
            [scripts.lib.dirs :as dirs]
            [scripts.lib.md :as md])
  (:import [java.nio.file Files StandardCopyOption]
           [java.util.concurrent Executors]))

;;; ---------------------------------------------------------------------------
;;; Markdown pages
;;; ---------------------------------------------------------------------------

(defn- basename [path] (.getName (io/file path)))
(defn- dirname [path] (.getParent (io/file path)))

(defn- indexed-siblings
  "Return sorted sibling directory names under DIR that have an index.md."
  [dir]
  (sort (filter #(let [subdir (io/file dir %)]
                   (and (.isDirectory subdir) (.exists (io/file subdir "index.md"))))
                (.list (io/file dir)))))

(def ^:private nav-js
  "<script>document.addEventListener('keydown',function(e){if(e.altKey||e.ctrlKey||e.metaKey)return;if(e.key==='ArrowLeft'){var a=document.getElementById('nav-prev');if(a)a.click();}if(e.key==='ArrowRight'){var a=document.getElementById('nav-next');if(a)a.click();}});</script>")

(defn- sibling-nav
  "Build a prev/next nav footer for SELF-NAME within PARENT-DIR."
  [parent-dir self-name parent-url]
  (let [siblings (vec (indexed-siblings parent-dir))
        pos (first (keep-indexed #(when (= %2 self-name) %1) siblings))]
    (if-not pos
      []
      (let [prev-name (when (pos? pos) (siblings (dec pos)))
            next-name (when (< pos (dec (count siblings))) (siblings (inc pos)))
            sibling-title (fn [name]
                            (or (dirs/read-frontmatter-display-title (str parent-dir "/" name "/index.md"))
                                (dirs/dir-name->display-name name)))
            prev-link (when prev-name
                        (let [t (sibling-title prev-name)]
                          [:a {:id "nav-prev"
                               :href (str parent-url "/" prev-name "/")
                               :title t}
                           [:span {:class "nav-arrow" :aria-hidden "true"} "←"]
                           [:span {:class "nav-label"} t]]))
            next-link (when next-name
                        (let [t (sibling-title next-name)]
                          [:a {:id "nav-next"
                               :href (str parent-url "/" next-name "/")
                               :title t}
                           [:span {:class "nav-label"} t]
                           [:span {:class "nav-arrow" :aria-hidden "true"} "→"]]))]
        (if (or prev-link next-link)
          [(cond-> [:nav {:id "page-nav"}]
             prev-link (conj prev-link)
             next-link (conj next-link))
           (h/raw nav-js)]
          [])))))

(defn render-md-page
  "Render the markdown page INPUT-FILE (relative to the repo root, or absolute)
as a full HTML document to the writer OUT."
  [input-file out]
  (let [cwd (System/getProperty "user.dir")
        ;; Derive backlink from the parent folder name and URL
        ;; e.g. templates/bible/scripture-readings/08-ruth/ruth-1/index.md
        ;;   -> backlink text "08-ruth", href "/bible/scripture-readings/08-ruth/"
        abs-path (if (str/starts-with? input-file "/") input-file (str cwd "/" input-file))
        content-dir (dirname abs-path)
        ;; For folder-style content (name/index.md), backlink points to the
        ;; containing collection; self-name is the current folder name.
        index? (= "index.md" (basename abs-path))
        self-name (when index? (basename content-dir))
        parent-dir (if index? (dirname content-dir) content-dir)
        parent-name (basename parent-dir)
        ;; Derive the URL by stripping the "templates" prefix from the parent dir
        templates-prefix (str cwd "/templates")
        ;; If parent-dir is outside templates/, we're at the site root -- no backlink.
        at-root? (not (str/starts-with? parent-dir templates-prefix))
        parent-url (if at-root? "/" (subs parent-dir (count templates-prefix)))
        backlink-header (if at-root?
                          []
                          [[:header [:div {:id "header"}
                                     [:span {:id "header-back"}
                                      [:a {:id "header-back-link" :href (str parent-url "/")}
                                       "↤" " " [:code parent-name]]]]]])
        ;; Prev/next nav -- only for folder-style index.md pages with siblings
        nav-footer (if (and index? (not at-root?) self-name)
                     (sibling-nav parent-dir self-name parent-url)
                     [])
        fm (md/read-frontmatter input-file)
        page-title (let [t (not-empty (:title fm))
                         s (not-empty (:subtitle fm))]
                     (cond
                       (and t s) (str t " - " s)
                       t t
                       s s
                       :else "Page"))
        head [[:meta {:charset "UTF-8"}]
              [:meta {:name "viewport" :content "width=device-width, initial-scale=1"}]
              [:link {:rel "stylesheet" :href "/shared/styles/openword-theme.css"}]
              [:title page-title]]]
    (md/md->html input-file out true
                 :head head
                 :frontmatter-title? true
                 :extra-body-prefix backlink-header
                 :extra-body-suffix nav-footer)))

;;; ---------------------------------------------------------------------------
;;; Driver
;;; ---------------------------------------------------------------------------

(def ^:private usage
  "Usage: bb scripts/render.clj [--force] [--out-dir DIR] [FILE...]

Renders templates/X.md and templates/X.html.clj to DIR/X.html (DIR defaults to
wwwroot). Run from the repo root; `make render` also mirrors assets first.

  FILE...        render only these sources (paths under templates/); default: all
  --force        render even when the output is newer than its source
                 (make render FORCE=1)
  --out-dir DIR  write pages under DIR instead of wwwroot
  -h, --help     show this help

Markdown pages render in parallel; templates render one at a time, each loaded
with *out* bound to its page.")

(def ^:private ignored-md-files #{"body.md" "README.md" "AGENTS.md" "CLAUDE.md"})

(defn- source-kind [path]
  (cond
    (str/ends-with? path ".html.clj") :template
    (and (str/ends-with? path ".md")
         (not (ignored-md-files (.getName (io/file path))))) :md))

(defn- all-sources
  "Every renderable file under templates/, skipping dot files and directories."
  []
  (->> (file-seq (io/file "templates"))
       (filter #(.isFile %))
       (map #(.getPath %))
       (remove #(some (fn [part] (str/starts-with? part ".")) (str/split % #"/")))
       (filter source-kind)
       sort))

(defn- output-path [out-dir src]
  (let [rel (subs src (count "templates/"))]
    (str out-dir "/" (str/replace rel #"(\.html\.clj|\.md)$" ".html"))))

(defn- stale? [src out]
  (let [o (io/file out)]
    (or (not (.exists o)) (< (.lastModified o) (.lastModified (io/file src))))))

(defn- write-atomically!
  "Run (RENDER writer) into a temp file next to OUT, then move it into place, so
a failed render never leaves a truncated page that looks up to date."
  [out render]
  (let [target (io/file out)
        _ (io/make-parents target)
        tmp (io/file (.getParentFile target) (str "." (.getName target) ".tmp"))]
    (try
      (with-open [w (io/writer tmp)]
        (render w))
      (Files/move (.toPath tmp) (.toPath target)
                  (into-array [StandardCopyOption/REPLACE_EXISTING StandardCopyOption/ATOMIC_MOVE]))
      (finally
        (io/delete-file tmp true)))))

(defn- render-one!
  "Render SRC to OUT. Returns nil on success or an error message."
  [src out]
  (try
    (write-atomically! out
                       (fn [w]
                         (case (source-kind src)
                           :md (render-md-page src w)
                           :template (binding [*out* w] (load-file src)))))
    (locking *err* (println (str "RENDER: " src " -> " out)))
    nil
    (catch Throwable e
      (str src ": " (or (ex-message e) e)))))

(defn- parse-args [args]
  (loop [[a & more] args opts {:out-dir "wwwroot" :files []}]
    (cond
      (nil? a) opts
      (#{"-h" "--help"} a) (assoc opts :help true)
      (= "--force" a) (recur more (assoc opts :force true))
      (= "--out-dir" a) (if (first more)
                          (recur (rest more) (assoc opts :out-dir (first more)))
                          (assoc opts :error "--out-dir needs a directory"))
      (str/starts-with? a "-") (assoc opts :error (str "unknown option " a))
      :else (recur more (update opts :files conj a)))))

(defn- fail! [message]
  (binding [*out* *err*]
    (println (str "render: " message))
    (println "Run `bb scripts/render.clj --help` for usage."))
  (System/exit 2))

(defn -main [& args]
  (let [{:keys [help error force out-dir files]} (parse-args args)]
    (when help (println usage) (System/exit 0))
    (when error (fail! error))
    (when-not (.isDirectory (io/file "templates"))
      (fail! "no templates/ directory here; run from the repo root"))
    (doseq [f files]
      (cond
        (not (.isFile (io/file f))) (fail! (str "no such file: " f))
        (not (str/starts-with? f "templates/")) (fail! (str f " is not under templates/ (give paths relative to the repo root)"))
        (not (source-kind f)) (fail! (str f " is not a renderable .md or .html.clj file"))))
    (let [jobs (for [src (if (seq files) files (all-sources))
                     :let [out (output-path out-dir src)]
                     :when (or force (stale? src out))]
                 [src out])
          {md-jobs :md templates :template} (group-by (comp source-kind first) jobs)
          pool (Executors/newFixedThreadPool (.availableProcessors (Runtime/getRuntime)))
          ;; Largest first, so the multi-MB Bible pages do not start last.
          md-futures (mapv (fn [[src out]] (.submit pool ^Callable (fn [] (render-one! src out))))
                           (sort-by #(- (.length (io/file (first %)))) md-jobs))
          md-errors (keep #(.get %) md-futures)
          _ (.shutdown pool)
          ;; Templates are top-level scripts that may def things, so one at a time.
          template-errors (doall (keep (fn [[src out]] (render-one! src out)) templates))
          errors (concat md-errors template-errors)]
      (when (seq errors)
        (binding [*out* *err*]
          (doseq [e errors] (println (str "render: FAILED " e)))
          (println (str "render: " (count errors) " page(s) failed; fix the source above and re-run make render")))
        (System/exit 1)))))

(when (= *file* (System/getProperty "babashka.file"))
  (apply -main *command-line-args*))
