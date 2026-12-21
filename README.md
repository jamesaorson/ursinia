# Ursinia

## Important Links

- [Website](https://ursinia.net)
- [Source Repository](https://github.com/jamesaorson/ursinia)
- [CI/CD Deployment](https://github.com/jamesaorson/ursinia/actions/workflows/deploy.yml)

## Developing

### Writing Clojure templates (preferred)

In [`templates/`](./templates/) is a copy of the site hierarchy, containing `*.html.clj` (and `*.md`) files, rendered with [Babashka](https://babashka.org) (`bb`).

Each `*.html.clj` file maps `1:1` with a file of the name `*.html`, so `todo/index.html.clj` maps to `todo/index.html`. Run `make render` to render what changed, `make render FORCE=1` to re-render everything, and `bb scripts/render.clj --help` for the renderer's options.

#### HTML

For HTML, there is a helper library present for constructing pages from [Hiccup](https://github.com/weavejester/hiccup): a node is a plain vector such as `[:a {:href "/x"} "text"]`, a group of nodes is a seq or list (not a vector), `nil` emits nothing, and `hiccup2.core/raw` emits a string unescaped. `(render-template title pagename body & {:keys [page-css? head]})` prints the page, linking `/<pagename>/styles/main.css` unless `:page-css? false`. A template's own directory is `(.getParent (java.io.File. *file*))`.

Here is an example, complete with demonstrating how to iterate over a list to generate HTML pages:

```clojure
(require '[scripts.lib.html :refer [render-template]])

(render-template "Ursinia - Example"
                 "example"
                 (list [:header [:div {:id "header"}
                                 [:span {:id "header-back"}
                                  [:a {:id "header-back-link" :href "/"}
                                   "↤ " [:code "ursinia"]]]]]
                       [:h1 [:a {:id "title" :href "#title" :class "list-item-internal-link"}
                             "Example"]]
                       [:div [:p "Why hello there!"]]
                       [:div [:ul (for [[href text] [["/something" "Dude"]
                                                    ["/else" "Oh Yeah"]
                                                    ["/why-not" "Oh boy"]]]
                                    [:li [:a {:href href} text]])]]))
```

The resulting output is minified, but if that output is then formatted, it would look like so:

```html
<!DOCTYPE html>
<html lang="en">
  <head>
    <title>Ursinia - Example</title>
    <meta charset="utf-8" />
    <meta content="width=device-width, initial-scale=1" name="viewport" />
    <link href="/shared/favicons/favicon.ico" rel="icon" type="image/x-icon" />
    <link href="/shared/styles/openword-theme.css" rel="stylesheet" />
    <link href="/example/styles/main.css" rel="stylesheet" />
  </head>
  <body>
    <header>
      <div id="header">
        <span id="header-back"
          ><a href="/" id="header-back-link"
            >↤ <code>ursinia</code></a
          ></span
        >
      </div>
    </header>
    <h1>
      <a class="list-item-internal-link" href="#title" id="title">Example</a>
    </h1>
    <div><p>Why hello there!</p></div>
    <div>
      <ul>
        <li><a href="/something">Dude</a></li>
        <li><a href="/else">Oh Yeah</a></li>
        <li><a href="/why-not">Oh boy</a></li>
      </ul>
    </div>
  </body>
</html>
```

### Writing Markdown

Put `{{word-count}}` in a `*.md` page to show the number of words below it, not counting headings. It is filled in on every render.

### Other

A template's page is whatever it prints to stdout, so it can skip `render-template` and print the page verbatim.

For example:

```clojure
;; templates/todo/some.html.clj
(require '[hiccup2.core :as h])

(println "<!DOCTYPE html>")
(println (str (h/html [:p "Some text, " (h/raw "<em>verbatim</em>") " and " 5])))
```

would result in `wwwroot/todo/some.html`:

```html
<!DOCTYPE html>
<p>Some text, <em>verbatim</em> and 5</p>
```

### Writing raw HTML

Write your code directly in [`wwwroot`](./wwwroot/)

## Deployment

This is done automatically when a push is done to the `main` branch: [`deploy.yml`](./.github/workflows/deploy.yml) renders the site and publishes `wwwroot/` to GitHub Pages.
