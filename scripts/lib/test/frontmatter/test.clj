;; Copyright (C) 2026
;;
;; Unit tests for frontmatter title/subtitle rendering, display-title lookup,
;; and render-md-page <title> composition.
;;
;; Usage (from the repo root):
;;   bb scripts/lib/test/frontmatter/test.clj
;;   bb scripts/lib/test/frontmatter/test.clj --regenerate

(ns scripts.lib.test.frontmatter.test
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [scripts.lib.dirs :as dirs]
            [scripts.lib.md :as md]
            [scripts.render :as render]))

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

(defn- with-temp-md [content f]
  (let [tmp (java.io.File/createTempFile "frontmatter-test-" ".md")]
    (try
      (spit tmp content)
      (f (.getPath tmp))
      (finally
        (io/delete-file tmp true)))))

(defn- render-md [path & opts]
  (let [w (java.io.StringWriter.)]
    (apply md/md->html path w false opts)
    (str w)))

(defn- render-page [path]
  (let [w (java.io.StringWriter.)]
    (render/render-md-page path w)
    (str w)))

(defn- run-tests []
  (with-temp-md "---\ntitle: Only Title\n---\n\nBody text.\n"
    (fn [path]
      (let [html (render-md path :frontmatter-title? true)
            default-html (render-md path)
            page-html (render-page path)]
        (assert-eq "title-only emits anchored h1 and no h2"
                   "<h1><a class=\"list-item-internal-link\" href=\"#only-title\" id=\"only-title\">Only Title</a></h1><p>Body text.</p>"
                   html)
        (assert-eq "frontmatter-title? default emits neither h1 nor h2"
                   "<p>Body text.</p>"
                   default-html)
        (assert-true "title-only page <title> is title"
                     (str/includes? page-html "<title>Only Title</title>"))
        (assert-true "title-only page puts h1 inside header-title and body inside main"
                     (and (str/includes? page-html "<header><div id=\"header\"><div id=\"header-title\"><h1><a class=\"list-item-internal-link\" href=\"#only-title\" id=\"only-title\">Only Title</a></h1></div></div></header>")
                          (str/includes? page-html "<main tabindex=\"-1\"><p>Body text.</p></main>")))
        (assert-eq "display-title falls back to title"
                   "Only Title"
                   (dirs/read-frontmatter-display-title path)))))

  (with-temp-md "---\ntitle: Scripture Reading\nsubtitle: \"1 Kings 1:1-27\"\n---\n\n1. First point.\n"
    (fn [path]
      (let [html (render-md path :frontmatter-title? true)
            default-html (render-md path)
            page-html (render-page path)]
        (assert-true "title+subtitle emits anchored h1"
                     (str/includes? html "<h1><a class=\"list-item-internal-link\" href=\"#scripture-reading\" id=\"scripture-reading\">Scripture Reading</a></h1>"))
        (assert-true "title+subtitle emits anchored h2 without nested scripture link"
                     (str/includes? html "<h2><a class=\"list-item-internal-link\" href=\"#1-kings-1:1-27\" id=\"1-kings-1:1-27\">1 Kings 1:1-27</a></h2>"))
        (assert-true "title+subtitle h1 precedes h2"
                     (< (str/index-of html "<h1") (str/index-of html "<h2")))
        (assert-eq "frontmatter-title? false suppresses both h1 and h2"
                   "<ol><li>First point.</li></ol>"
                   default-html)
        (assert-true "title+subtitle page <title> combines title and subtitle"
                     (str/includes? page-html "<title>Scripture Reading - 1 Kings 1:1-27</title>"))
        (assert-true "title+subtitle page puts h1 and h2 inside header-title and list inside main"
                     (and (str/includes? page-html "<header><div id=\"header\"><div id=\"header-title\"><h1><a class=\"list-item-internal-link\" href=\"#scripture-reading\" id=\"scripture-reading\">Scripture Reading</a></h1><h2><a class=\"list-item-internal-link\" href=\"#1-kings-1:1-27\" id=\"1-kings-1:1-27\">1 Kings 1:1-27</a></h2></div></div></header>")
                          (str/includes? page-html "<main tabindex=\"-1\"><ol><li>First point.</li></ol></main>")))
        (assert-eq "display-title prefers subtitle"
                   "1 Kings 1:1-27"
                   (dirs/read-frontmatter-display-title path)))))

  (with-temp-md "# Hoisted Heading\n\nBody paragraph.\n"
    (fn [path]
      (let [page-html (render-page path)]
        (assert-true "body h1 is hoisted into header-title when no frontmatter title"
                     (and (str/includes? page-html "<header><div id=\"header\"><div id=\"header-title\"><h1><a class=\"list-item-internal-link\" href=\"#hoisted-heading\" id=\"hoisted-heading\">Hoisted Heading</a></h1></div></div></header>")
                          (str/includes? page-html "<main tabindex=\"-1\"><p>Body paragraph.</p></main>"))))))

  (with-temp-md "No frontmatter here.\n"
    (fn [path]
      (assert-eq "display-title returns nil when neither present"
                 nil
                 (dirs/read-frontmatter-display-title path))))

  (println (str "Frontmatter tests: " @passes " passed, " @failures " failed"))
  (zero? @failures))

(let [mode (or (first *command-line-args*) "test")]
  (case mode
    "--regenerate" (System/exit 0)
    "test" (System/exit (if (run-tests) 0 1))
    (do (binding [*out* *err*]
          (println (str "Unknown mode: " mode " (expected: test | --regenerate)")))
        (System/exit 2))))
