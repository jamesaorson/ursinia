(require '[scripts.lib.html :as html]
         '[scripts.lib.task :as task])

(let [task-dir (str (.getParent (java.io.File. *file*)) "/.tasks")]
  (html/render-template "Ursinia - Papa - Seminary" "papa"
                   (list [:header
                       [:div {:id "header"}
                            [:span {:id "header-back"}
                                  [:a {:id "header-back-link"
                                        :href ".."}
                                     "↤" " " [:code "papa"]]]]]
                     [:main {:style "padding-bottom: 1rem;"}
                       (task/render-list task-dir "courses/PT500-the_call_to_the_ministry")])))
