(require '[scripts.lib.dirs :as dirs]
         '[scripts.lib.html :as html])

(html/render-template "Ursinia - Bible - Scripture Readings" "bible"
                 (list [:header
                     [:div {:id "header"}
                          [:span {:id "header-back"}
                                [:a {:id "header-back-link"
                                      :href "/bible"}
                                   "↤" " " [:code "bible"]]]]]
                   [:h1
                     [:a {:id "title"
                           :href "#title"
                           :class "list-item-internal-link"}
                        "Scripture Readings"]]
                   [:div
                     [:ul (map (fn [dir]
                            [:li [:a {:href (str "/bible/scripture-readings/" dir)}
                                  (dirs/dir-name->display-name dir)]])
                          (dirs/list-subdirs (.getParent (java.io.File. *file*))))]]))

