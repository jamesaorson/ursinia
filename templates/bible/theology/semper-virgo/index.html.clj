(require '[scripts.lib.content-index :refer [render-section-directory-index]])

(render-section-directory-index "Theology" "bible" "/bible/theology"
                                (str (.getParent (java.io.File. *file*)) "/body.md"))
