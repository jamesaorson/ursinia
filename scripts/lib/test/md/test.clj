;; Copyright (C) 2026
;;
;; Markdown fixture tests: each scripts/lib/test/md/**/*.md renders and must
;; equal its coordinated .html file byte for byte.
;;
;; Usage (from the repo root):
;;   bb scripts/lib/test/md/test.clj                 run the fixtures
;;   bb scripts/lib/test/md/test.clj --regenerate    rewrite every .html fixture

(ns scripts.lib.test.md.test
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [scripts.lib.md :as md]))

(def ^:private default-root "scripts/lib/test/md")

(defn- md->html-fixture-path [md-path]
  (str (subs md-path 0 (- (count md-path) 3)) ".html"))

(defn- collect-md-files [dir]
  (mapcat (fn [name]
            (let [path (str dir "/" name)]
              (cond
                (.isDirectory (io/file path)) (collect-md-files path)
                (str/ends-with? path ".md") [path]
                :else [])))
          (sort (.list (io/file dir)))))

(defn- render-md-file [path]
  (let [w (java.io.StringWriter.)]
    (md/md->html path w)
    (str w)))

(defn md-test
  "Render each markdown fixture in ROOT and compare it with its matching .html file.
Returns true on success and false if any fixture fails."
  ([] (md-test default-root))
  ([root]
   (let [results (doall
                  (for [md-path (sort (collect-md-files root))]
                    (let [html-path (md->html-fixture-path md-path)
                          actual (render-md-file md-path)
                          expected (when (.exists (io/file html-path)) (slurp html-path))]
                      (cond
                        (nil? expected)
                        (do (println (str "FAIL " md-path " (missing coordinated html fixture " html-path ")"))
                            :fail)
                        (= actual expected)
                        (do (println (str "PASS " md-path)) :pass)
                        :else
                        (do (println (str "FAIL " md-path " (render output differs from " html-path ")"))
                            :fail)))))
         {:keys [pass fail] :or {pass 0 fail 0}} (frequencies results)]
     (println (str "Fixtures: " pass " passed, " fail " failed"))
     (zero? fail))))

(defn md-regenerate-fixtures
  "Render each markdown fixture in ROOT and overwrite its coordinated .html file."
  ([] (md-regenerate-fixtures default-root))
  ([root]
   (let [md-files (sort (collect-md-files root))]
     (doseq [md-path md-files]
       (let [html-path (md->html-fixture-path md-path)]
         (spit html-path (render-md-file md-path))
         (println (str "WROTE " html-path))))
     (println (str "Regenerated " (count md-files) " fixture file(s)")))))

(let [mode (or (first *command-line-args*) "test")]
  (case mode
    "--regenerate" (do (md-regenerate-fixtures) (System/exit 0))
    "test" (System/exit (if (md-test) 0 1))
    (do (binding [*out* *err*]
          (println (str "Unknown mode: " mode " (expected: test | --regenerate)")))
        (System/exit 2))))
