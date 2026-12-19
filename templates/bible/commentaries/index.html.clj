(require '[scripts.lib.html :as html])

(html/render-template
 "Ursinia - Bible - Commentaries"
 "bible"
 (list [:header
        [:div {:id "header"}
         [:span {:id "header-back"}
          [:a {:id "header-back-link" :href "/bible"}
           "↤" " " [:code "bible"]]]]]
       [:h1
        [:a {:id "title" :href "#title" :class "list-item-internal-link"}
         "Commentaries"]]
       [:div
        [:ul
         (map (fn [[href text]]
                [:li [:a {:href href} text]])
              [["/bible/commentaries/ursinia" "Ursinia"]
               ["/bible/commentaries/john-gill" "John Gill's Exposition of the Entire Bible"]])]]))
