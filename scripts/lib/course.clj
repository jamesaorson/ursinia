(ns scripts.lib.course)

(defn render-section [[section date] done?]
  {:content [:span [:a {:href "https://gatech.instructure.com"}
                    section]
             (when date (str " (Due: " date ")"))]
   :done? done?})

(defn render [completed todo]
  (concat (map #(render-section % true) completed)
          (map #(render-section % false) todo)))

(defn render-assignment [title href date]
  [[:span [:a {:href href} title]] date])
