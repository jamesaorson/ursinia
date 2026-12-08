(require '[clojure.string :as str]
         '[scripts.lib.html :as html])

(html/render-template "Sitemap" "sitemap"
                 (list [:h1 [:a {:id "title"
                             :class "list-item-internal-link"
                             :href "#title"}
                          "Sitemap"]]
                   [:div [:ul (map (fn [link]
                                    [:li [:a {:href (str "/" (str/lower-case link))}
                                          link]])
                                  ["Home"
                                   "Charter"
                                   "Bible"
                                   "Todo"
                                   "Food"
                                   "Papa"
                                   "Mama"
                                   "Sunshine"
                                   "Harmony"
                                   "Exo"])]])
                 :page-css? false)

