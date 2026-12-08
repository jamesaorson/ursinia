(require '[clojure.string :as str]
         '[scripts.lib.html :as html]
         '[scripts.lib.task :as task])

(let [task-dir (str (.getParent (java.io.File. *file*)) "/../.tasks")
      render-list (fn [id] (task/render-list task-dir id))]
  (html/render-template "Ursinia - Papa - Seminary Courses" "papa"
                   (list [:header
                       [:div {:id "header"}
                            [:span {:id "header-back"}
                                  [:a {:id "header-back-link"
                                        :href ".."}
                                     "↤" " " [:code "seminary"]]]]]
                     [:main {:style "padding-bottom: 1rem;"}
                       [:div {:style "float: left"}
                          [:h2 "All Courses"]
                          (let [files (sort (filter #(str/ends-with? % ".clj")
                                                   (.list (java.io.File. (str task-dir "/courses")))))]
                            (map (fn [file]
                                   (render-list (str "courses/" (subs file 0 (- (count file) 4)))))
                                 files))]])))
