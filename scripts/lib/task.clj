(ns scripts.lib.task
  (:require [scripts.lib.html :refer [bool->string]]))

(defn- render-list-item [{:keys [content done?]}]
  [:li [:span {:style "font-family: monospace;"}
        [:input (if done?
                  {:type "checkbox"
                   :checked (bool->string done?)}
                  {:type "checkbox"})]
        content]])

(defn- render-list* [tasks]
  (let [normalized-tasks (if (sequential? tasks) tasks ())]
    [:ul {:style "list-style-type: none;"}
     [:li [:div [:ul {:style "list-style-type: none;"}
                 (if (empty? normalized-tasks)
                   [:li "No tasks"]
                   (map render-list-item normalized-tasks))]]]]))

(defn- normalize-definition [id task-definition]
  (let [tasks (when (map? task-definition) (:tasks task-definition))
        title (when (map? task-definition) (:title task-definition))]
    (cond
      ;; Standard shape: {:title ... :tasks [...]}.
      tasks {:title (or title id)
             :tasks tasks}
      ;; Day-grouped shape: [{:day ... :tasks [...]} ...].
      (and (sequential? task-definition)
           (seq task-definition)
           (map? (first task-definition))
           (:tasks (first task-definition)))
      (let [{:keys [day] day-tasks :tasks} (first task-definition)]
        {:title (if day (str id " (" day ")") id)
         :tasks (if (sequential? day-tasks) day-tasks ())})
      :else {:title id
             :tasks ()})))

(defn- load-by-id [dir id]
  (load-file (str dir "/" id ".clj")))

(defn render-list [task-dir id]
  (let [{:keys [title tasks]} (normalize-definition id (load-by-id task-dir id))]
    [:section
     [:h2 {:id id}
      [:a {:href (str "#" id)} title]]
     (render-list* tasks)]))
