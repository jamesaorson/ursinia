(ns scripts.lib.content-index
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [hiccup2.core :as h]
            [scripts.lib.dirs :as dirs]
            [scripts.lib.html :as html]
            [scripts.lib.md :as md]))

(defn- cwd [] (System/getProperty "user.dir"))

(defn- script-dir
  "Directory of the template being rendered. *file* is bound both when bb runs
the template as a script and when scripts/render.clj load-files it."
  []
  (let [path (.getParent (.getAbsoluteFile (io/file *file*)))]
    (if (str/starts-with? path "/")
      path
      (str (cwd) "/" path))))

(defn- path->url [path]
  (let [templates-prefix (str (cwd) "/templates")]
    (if (str/starts-with? path templates-prefix)
      (subs path (count templates-prefix))
      "/")))

(defn- asset-dir-for
  "Parallel directory under assets/ for the template directory at URL-PREFIX."
  [url-prefix]
  (str (cwd) "/assets" url-prefix))

(defn- list-asset-files
  "Sorted regular filenames in the assets/ directory mirroring URL-PREFIX.
Content directories keep their downloadable sources (CSV tables, PDFs) under
assets/ rather than templates/, so those files are invisible to the template
walk and have to be picked up here."
  [url-prefix]
  (let [dir (asset-dir-for url-prefix)]
    (sort (filter #(.isFile (io/file dir %)) (.list (io/file dir))))))

(defn- asset-file->link-item [url-prefix filename]
  [:li [:a {:href (str "/assets" url-prefix "/" filename)} [:code filename]]])

(defn- indexed-subdirs [dir]
  (filter (fn [name]
            (some #(.exists (io/file dir name %)) ["index.html.clj" "index.md"]))
          (dirs/list-subdirs dir)))

(defn- md-stem [filename]
  (subs filename 0 (- (count filename) 3)))

(defn- md-file->link-item [url-prefix dir filename]
  (let [stem (md-stem filename)]
    [:li [:a {:href (str url-prefix "/" stem)}
          (or (dirs/read-frontmatter-display-title (str dir "/" filename)) stem)]]))

(defn- subdir-title [root-dir subdir]
  (let [index-md (str root-dir "/" subdir "/index.md")]
    (or (and (.exists (io/file index-md))
             (dirs/read-frontmatter-display-title index-md))
        (dirs/dir-name->display-name subdir))))

(defn- subdir->link-item [url-prefix root-dir subdir]
  [:li [:a {:href (str url-prefix "/" subdir)} (subdir-title root-dir subdir)]])

(defn render-section-directory-index
  "Print the directory index page for the calling template's directory.
BODY, when given, is markdown (anything slurp accepts: a path or reader)
rendered below the listing."
  [section-title pagename section-root-url & [body]]
  (let [dir (script-dir)
        url-prefix (path->url dir)
        root? (= url-prefix section-root-url)
        display-name (if root? section-title (dirs/dir-name->display-name (.getName (io/file dir))))
        parent-dir (.getParent (io/file dir))
        back-href (if root? "/bible" (path->url parent-dir))
        back-label (if root? "bible" (.getName (io/file parent-dir)))
        items (concat (map #(subdir->link-item url-prefix dir %) (indexed-subdirs dir))
                      (map #(md-file->link-item url-prefix dir %) (dirs/list-md-files dir))
                      (map #(asset-file->link-item url-prefix %) (list-asset-files url-prefix)))
        body-node (when body
                    [:section {:class "directory-readme"}
                     (h/raw (let [w (java.io.StringWriter.)]
                              (md/md->html body w false)
                              (str w)))])]
    (html/render-template (str "Ursinia - Bible - " display-name) pagename
                          [[:header
                            [:div {:id "header"}
                             [:span {:id "header-back"}
                              [:a {:id "header-back-link" :href back-href}
                               "↤" " " [:code back-label]]]]]
                           [:h1
                            [:a {:id "title" :href "#title" :class "list-item-internal-link"}
                             display-name]]
                           [:div (into [:ul] items)]
                           body-node])))
