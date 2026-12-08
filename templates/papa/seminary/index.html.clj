(require '[scripts.lib.html :as html]
         '[scripts.lib.task :as task])

(let [task-dir (str (.getParent (java.io.File. *file*)) "/.tasks")
      render-list (fn [id] (task/render-list task-dir id))]

  (html/render-template "Ursinia - Papa - Seminary" "papa"
                   (list [:header
                       [:div {:id "header"}
                            [:span {:id "header-back"}
                                  [:a {:id "header-back-link"
                                        :href ".."}
                                     "↤" " " [:code "papa"]]]]]
                     [:main {:style "padding-bottom: 1rem;"}
                       [:div {:style "float: left"}
                          [:h2 "Tasks with no artifacts..."]
                          (render-list "courses/no-artifact/BS500-biblical_greek")
                          (render-list "courses/no-artifact/BS501-biblical_hebrew")
                          (render-list "courses/no-artifact/TH620-the_westminster_standards")
                          [:h2 [:a {:href "/papa/seminary/courses"} "Link to all courses"]]]])))
