(ns scripts.lib.html
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [hiccup2.core :as h])
  (:import [java.time LocalDate]))

(def ^:private months
  ["January" "February" "March" "April" "May" "June"
   "July" "August" "September" "October" "November" "December"])

(defn bool->string [x]
  (if x "true" "false"))

(defn string->bool [x]
  (= x "true"))

(defn int->month [x]
  (if (and (integer? x) (<= 1 x 12))
    (nth months (dec x))
    (throw (ex-info (str "int->month: invalid month " x) {:month x}))))

(def current-year (.getYear (LocalDate/now)))

(def current-month (int->month (.getMonthValue (LocalDate/now))))

(def current-month-lower (str/lower-case current-month))

(def focus-main-js
  "<script>(function(){var m=document.querySelector('main');if(m&&document.activeElement===document.body)m.focus({preventScroll:true});})();</script>")

(defn merge-title-into-header
  "Place TITLE-NODES inside #header-title within HEADER-NODE, creating the
<header><div id=\"header\">...</div></header> wrapper if HEADER-NODE is nil."
  [header-node title-nodes]
  (if (empty? title-nodes)
    header-node
    (let [title-div (into [:div {:id "header-title"}] title-nodes)]
      (cond
        (nil? header-node)
        [:header [:div {:id "header"} title-div]]

        (and (vector? header-node)
             (= :header (first header-node))
             (let [child (second header-node)]
               (and (vector? child)
                    (= :div (first child))
                    (map? (second child))
                    (= "header" (:id (second child))))))
        (into [:header (conj (second header-node) title-div)]
              (drop 2 header-node))

        :else
        (conj header-node title-div)))))

(defn- page-nav-node? [n]
  (and (vector? n)
       (= :nav (first n))
       (map? (second n))
       (= "page-nav" (:id (second n)))))

(defn- ensure-tabindex [main-node]
  (if (map? (second main-node))
    (update main-node 1 merge {:tabindex "-1"})
    (into [:main {:tabindex "-1"}] (rest main-node))))

(defn- structure-page-body [body]
  (let [nodes (vec (remove nil? body))
        [header-node after-header] (if (and (seq nodes)
                                            (vector? (first nodes))
                                            (= :header (ffirst nodes)))
                                     [(first nodes) (subvec nodes 1)]
                                     [nil nodes])
        [title-nodes remaining] (if (and (seq after-header)
                                         (vector? (first after-header))
                                         (= :h1 (ffirst after-header)))
                                  [[(first after-header)] (subvec after-header 1)]
                                  [[] after-header])
        nav-idx (first (keep-indexed #(when (page-nav-node? %2) %1) remaining))
        [content footer] (if nav-idx
                           [(subvec remaining 0 nav-idx) (subvec remaining nav-idx)]
                           [remaining []])
        final-header (merge-title-into-header header-node title-nodes)
        main-node (if (and (= 1 (count content))
                           (vector? (first content))
                           (= :main (ffirst content)))
                    (ensure-tabindex (first content))
                    (into [:main {:tabindex "-1"}] content))]
    (cond-> []
      final-header (conj final-header)
      true (conj main-node)
      (seq footer) (into footer)
      true (conj (h/raw focus-main-js)))))

(defn render-template
  "Print a full HTML page to *out*: TITLE in the head, BODY (a seq of Hiccup
nodes) in the body. PAGENAME picks /<pagename>/styles/main.css unless
:page-css? is false. :head replaces the default head nodes."
  [title pagename body & {:keys [page-css? head] :or {page-css? true}}]
  (let [head (or head
                 (cond-> [[:meta {:charset "utf-8"}]
                          [:meta {:name "viewport"
                                  :content "width=device-width, initial-scale=1"}]
                          [:link {:rel "icon"
                                  :type "image/x-icon"
                                  :href "/shared/favicons/favicon.ico"}]
                          [:link {:rel "stylesheet"
                                  :href "/shared/styles/openword-theme.css"}]]
                   page-css? (conj [:link {:rel "stylesheet"
                                           :href (str "/" pagename "/styles/main.css")}])))]
    (println (str (h/html (list (h/raw "<!DOCTYPE html>")
                                [:html {:lang "en"}
                                 (into [:head [:title title]] head)
                                 (into [:body] (structure-page-body body))]))))))

;;; ---------------------------------------------------------------------------
;;; String-built pages
;;;
;;; The renderers that write tens of thousands of small pages (commentaries,
;;; Bible subroutes) append to a StringBuilder instead of building Hiccup.
;;; ---------------------------------------------------------------------------

(def nav-js
  "Arrow-key shortcuts for the #nav-prev and #nav-next links."
  "<script>document.addEventListener('keydown',function(e){if(e.altKey||e.ctrlKey||e.metaKey)return;if(e.key==='ArrowLeft'){var a=document.getElementById('nav-prev');if(a)a.click();}if(e.key==='ArrowRight'){var a=document.getElementById('nav-next');if(a)a.click();}});</script>")

(def ^:private inline-nav-style
  "<style>.compact-links{list-style:none;padding:0;display:flex;flex-wrap:wrap;gap:0.4rem 0.65rem;margin:0.5rem 0 1rem;}.compact-links li{margin:0;}.verse-text{border-left:3px solid var(--link-color-start);margin:1rem 0;padding:0.25rem 0 0.25rem 1rem;}.verse-links{font-size:0.85em;margin-top:0.25rem;}</style>")

(defn escape-html [^String s]
  (-> (or s "")
      (str/replace "&" "&amp;")
      (str/replace "<" "&lt;")
      (str/replace ">" "&gt;")
      (str/replace "\"" "&quot;")
      (str/replace "'" "&#39;")))

(defn append-page!
  "Replace the contents of SB with a full HTML page wrapping BODY (an HTML string)."
  [^StringBuilder sb ^String title ^String body]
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
  (.append sb focus-main-js)
  (.append sb "</body></html>"))

(defn append-header!
  "Append the sticky header: a backlink to HREF, TITLE, and an optional subtitle."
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

(defn append-nav!
  "Append the #page-nav footer. A nil href omits that side."
  [^StringBuilder sb prev-href prev-label next-href next-label]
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

(defn write-file!
  "Write CONTENT to PATH, creating parent directories."
  [path ^String content]
  (let [f (io/file path)]
    (.mkdirs (.getParentFile f))
    (spit f content)))

(defn up-to-date?
  "True if TARGET-PATH exists and is at least as new as every one of INPUT-PATHS."
  [target-path input-paths]
  (let [target (io/file target-path)]
    (and (.exists target)
         (let [target-mtime (.lastModified target)]
           (every? #(let [f (io/file %)]
                      (and (.exists f) (<= (.lastModified f) target-mtime)))
                   input-paths)))))
