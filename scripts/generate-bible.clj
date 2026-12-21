;; Copyright (C) 2026
;;
;; Generate one amalgamated markdown file per Bible version from the plain-text
;; sources in assets/bible/data/versions/. Output is deterministic: a run that
;; would not change a file leaves it untouched, so `make render` does not
;; re-render several megabytes of markdown for nothing.
;;
;; Invoked through ./scripts/generate-bible.sh, which anchors the working directory
;; to the repo root so the relative paths in scripts.lib.bible resolve.

(ns scripts.generate-bible
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [scripts.lib.bible :as bible]))

(def ^:private program "generate-bible")

(defn- usage []
  (println (str "Usage: ./scripts/" program " [OPTIONS] [VERSION ...]"))
  (println)
  (println "Generate an amalgamated markdown file for each Bible version from its")
  (println "plain-text source. With no VERSION arguments, every version is generated.")
  (println)
  (println "Options:")
  (println "  -h, --help         Show this help")
  (println "  -v, --version ID   Generate only version ID (repeatable)")
  (println "  -c, --check        Report whether output is up to date; write nothing.")
  (println "                     Exits non-zero if any file would change.")
  (println)
  (println "Versions:")
  (doseq [version bible/bible-versions]
    (let [id (bible/version-id version)]
      (println (str "  " id (str/join (repeat (max 1 (- 8 (count id))) " "))
                    (bible/version-title version)))))
  (println)
  (println "Examples:")
  (println "  make bible                 Generate every version")
  (println "  make bible/check           Verify committed output is up to date")
  (println (str "  ./scripts/" program " bsb")))

(defn- die [message]
  (binding [*out* *err*]
    (println (str program ": " message)))
  (System/exit 1))

;;; ---------------------------------------------------------------------------
;;; Markdown rendering
;;; ---------------------------------------------------------------------------

;; The verse number is itself a link to the verse's own anchor: it renders as an
;; ordinary link, so it is visibly clickable and a reader can lift a shareable
;; URL straight out of the address bar. The id stays on the paragraph so the
;; whole verse remains the scroll target.
(defn- write-verse [^StringBuilder sb version verse]
  (let [text (bible/verse-text verse)
        body (if (= "" text)
               (str "*" (bible/omitted-verse-note version) "*")
               text)
        anchor (bible/verse-anchor-id verse)]
    (.append sb (str "**[" (bible/verse-number verse) "](#" anchor ")** " body " {#" anchor "}\n\n"))))

(defn- render-version-markdown
  "Render VERSES as a single markdown document string."
  [version headers verses]
  (let [sb (StringBuilder.)]
    (.append sb "---\n")
    (.append sb (str "title: " (bible/version-title version) "\n"))
    ;; The renderer links bare scripture references in prose. On the scripture
    ;; itself that would be self-referential, so opt this page out.
    (.append sb "scripture-links: false\n")
    (.append sb "---\n\n")
    (doseq [line (take (bible/version-attribution-line-count version) headers)]
      (.append sb (str line "\n\n")))
    ;; Drill-down links to the pages scripts/render_bible.clj writes. They sit
    ;; beside the headings rather than in them, which keeps the #anchor links.
    (.append sb (str "Read by book: "
                     (str/join " · " (map #(str "[" (bible/book-display-name %) "]("
                                                (bible/text-url version (bible/book-slug %)) ")")
                                          (distinct (map bible/verse-book verses))))
                     "\n\n"))
    (loop [rest verses book nil chapter nil]
      (when-let [[verse & more] (seq rest)]
        (let [verse-book (bible/verse-book verse)
              verse-chapter (bible/verse-chapter verse)
              new-book? (not= book verse-book)
              new-chapter? (or new-book? (not= chapter verse-chapter))]
          (when new-book?
            (.append sb (str "## " (bible/book-display-name verse-book) "\n\n"
                             "[Open " (bible/book-display-name verse-book) " on its own page]("
                             (bible/text-url version (bible/book-slug verse-book)) ")\n\n")))
          (when new-chapter?
            (.append sb (str "### " (bible/book-display-name verse-book) " " verse-chapter "\n\n"
                             "[Open " (bible/book-display-name verse-book) " " verse-chapter " on its own page]("
                             (bible/text-url version (bible/book-slug verse-book) verse-chapter) ")\n\n")))
          (write-verse sb version verse)
          (recur more verse-book verse-chapter))))
    (str sb)))

;;; ---------------------------------------------------------------------------
;;; Generation
;;; ---------------------------------------------------------------------------

(defn- read-existing [path]
  (when (.exists (io/file path))
    (slurp path)))

(defn- generate-version
  "Generate VERSION. Returns :wrote, :unchanged, or :stale (check mode only)."
  [version check?]
  (let [[headers verses] (bible/parse-bible-file version)
        markdown (render-version-markdown version headers verses)
        path (bible/version-output-path version)
        existing (read-existing path)
        id (bible/version-id version)]
    (cond
      (= existing markdown)
      (do (println (str "  " id ": unchanged (" (count verses) " verses)"))
          :unchanged)

      check?
      (do (println (str "  " id ": OUT OF DATE ("
                        (if existing "content differs" "not generated yet") ")"))
          :stale)

      :else
      (do (io/make-parents path)
          (spit path markdown)
          (println (str "  " id ": wrote " path " (" (count verses) " verses, "
                        (count markdown) " bytes)"))
          :wrote))))

(defn- resolve-versions
  "Turn a list of version id strings into version records, or die."
  [ids]
  (if (empty? ids)
    bible/bible-versions
    (mapv #(or (bible/version-by-id %)
               (die (str "unknown version " (pr-str %)
                         "\n  known versions: " (str/join ", " (map bible/version-id bible/bible-versions))
                         "\n  run with --help for usage")))
          ids)))

(defn- parse-args
  "Return {:help? :check? :ids} from ARGS, or die on an unknown option."
  [args]
  (loop [args args opts {:help? false :check? false :ids []}]
    (if-let [[arg & more] (seq args)]
      (cond
        (#{"-h" "--help"} arg) (recur more (assoc opts :help? true))
        (#{"-c" "--check"} arg) (recur more (assoc opts :check? true))
        (#{"-v" "--version"} arg)
        (if-let [id (first more)]
          (recur (rest more) (update opts :ids conj id))
          (die (str "option " arg " requires a version ID\n  run with --help for usage")))
        (str/starts-with? arg "--version=")
        (recur more (update opts :ids conj (subs arg (count "--version="))))
        (and (str/starts-with? arg "-") (not= "-" arg))
        (die (str "unknown option " arg "\n  run with --help for usage"))
        :else (recur more (update opts :ids conj arg)))
      opts)))

(defn -main [& args]
  (let [{:keys [help? check? ids]} (parse-args args)]
    (when help?
      (usage)
      (System/exit 0))
    (let [versions (resolve-versions (distinct ids))
          _ (println (str (if check? "Checking" "Generating") ": " (count versions) " version(s)"))
          results (try
                    (mapv #(generate-version % check?) versions)
                    (catch clojure.lang.ExceptionInfo e
                      (die (ex-message e))))]
      (when (some #{:stale} results)
        (die "generated markdown is out of date -- run `make bible` to regenerate"))
      (System/exit 0))))

(apply -main *command-line-args*)
