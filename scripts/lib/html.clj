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
                                 (into [:body] body)]))))))
