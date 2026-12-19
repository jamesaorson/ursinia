(ns scripts.lib.html
  (:require [clojure.string :as str]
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
