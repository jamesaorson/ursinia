(require '[scripts.lib.html :as html])

(html/render-template "Ursinia - Todo" "todo"
                 (list [:header
                     [:div {:id "header"}
                          [:span {:id "header-back"}
                                [:a {:id "header-back-link"
                                      :href "/"}
                                   "↤" " " [:code "ursinia"]]]]]
                   [:div
                     [:h2 {:id "renovation"}
                         [:a {:href "#renovation"}
                            "Undergoing renovation"]]]))
