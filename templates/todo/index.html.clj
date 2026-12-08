(require '[scripts.lib.html :as html])

(html/render-template "Ursinia - Todo" "todo"
                 (list [:header
                     [:div {:id "header"}
                          [:span {:id "header-sitemap"}
                                [:a {:id "header-back-link"
                                      :href "/sitemap"}
                                   "↤" " " [:code "sitemap"]]]]]
                   [:div
                     [:h2 {:id "renovation"}
                         [:a {:href "#renovation"}
                            "Undergoing renovation"]]]))
