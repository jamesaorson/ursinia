(require '[scripts.lib.html :as html]
         '[scripts.lib.task :as task])

(let [task-dir (str (.getParent (java.io.File. *file*)) "/.tasks")
      render-list (fn [id] (task/render-list task-dir id))]

  (html/render-template "Ursinia - Papa - Todo" "papa"
                   (list [:header
                       [:div {:id "header"}
                            [:span {:id "header-back"}
                                  [:a {:id "header-back-link"
                                        :href ".."}
                                     "↤" " " [:code "papa"]]]]]
                     [:main {:style "padding-bottom: 1rem;"}
                       [:div {:style "float: left"}
                          (render-list "daily/03-15-2026")
                          (render-list "weekly")]
                       [:div {:style "float: right"}
                          (render-list "monthly")
                          (render-list "annual")
                          (render-list "ongoing")]])))
