(require '[scripts.lib.course :as course])

(let [todo
      (list
        (course/render-assignment
          "Memorize: Westminster Shorter Catechism"
          "https://www.opc.org/sc.html"
          nil))
      completed
      (reverse
        (list))]
  {:title "TH620 - The Westminster Standards"
   :tasks (course/render completed todo)})
