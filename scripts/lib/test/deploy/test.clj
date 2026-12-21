;; Copyright (C) 2026
;;
;; Tests for the Makefile's deploy/* targets. Each case runs make against a
;; temp directory, with sudo disabled and nginx/systemctl/bb/etc. stubbed on PATH, so
;; nothing on this machine is touched.
;;
;; Usage (from the repo root):
;;   bb scripts/lib/test/deploy/test.clj

(ns scripts.lib.test.deploy.test
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [clojure.string :as str]))

(def ^:private failures (atom 0))
(def ^:private passes (atom 0))

(defn- assert-true [label pred]
  (if pred
    (do (swap! passes inc) (println (str "PASS " label)))
    (do (swap! failures inc) (println (str "FAIL " label)))))

(defn- stub! [root command script]
  (let [file (fs/path root "bin" command)]
    (fs/create-dirs (fs/parent file))
    (spit (str file) (str "#!/usr/bin/env bash\n" script "\n"))
    (fs/set-posix-file-permissions file "rwxr-xr-x")))

;; The Makefile needs GNU make 4 (.ONESHELL); macOS ships 3.81 as `make`.
(def ^:private make (if (fs/which "gmake") "gmake" "make"))

(defn- run-make
  "Runs make with every deploy path under `root`. Extra args come last, so they win."
  [root & args]
  (apply p/shell {:out :string :err :out :continue true
                  :extra-env {"PATH" (str root "/bin:" (System/getenv "PATH"))
                              "MAKEFLAGS" ""}}
         make "SUDO="
         (str "NGINX_DIR=" root "/nginx")
         (str "WEBROOT=" root "/www")
         (str "ACME_WEBROOT=" root "/acme")
         (str "CERT_DIR=" root "/cert")
         args))

(defn- with-host [f]
  (fs/with-temp-dir [dir {}]
    (let [root (str dir)]
      (stub! root "nginx" "exit 0")
      (stub! root "systemctl" (str "echo \"$@\" >> " root "/systemctl.log"))
      (f root))))

(defn- site [root] (fs/path root "nginx/sites-available/ursinia.conf"))
(defn- enabled [root] (fs/path root "nginx/sites-enabled/ursinia.conf"))
(defn- snippet [root] (fs/path root "nginx/snippets/ursinia-static.conf"))
(defn- add-cert! [root]
  (fs/create-dirs (fs/path root "cert"))
  (spit (str root "/cert/fullchain.pem") "cert"))

(defn- test-nginx []
  (with-host
    (fn [root]
      (let [{:keys [exit]} (run-make root "deploy/nginx")
            conf (slurp (str (site root)))
            static (slurp (str (snippet root)))]
        (assert-true "deploy/nginx succeeds without a certificate" (zero? exit))
        (assert-true "no certificate installs the HTTP config"
                     (and (str/includes? conf "listen 80;") (not (str/includes? conf "listen 443"))))
        (assert-true "the vhost names both domains"
                     (str/includes? conf "server_name ursinia.net www.ursinia.net;"))
        (assert-true "the snippet serves WEBROOT"
                     (str/includes? static (str "root " root "/www;")))
        (assert-true "no placeholder survives rendering"
                     (not (re-find #"@[A-Z_]+@" (str conf static))))
        (assert-true "the site is enabled by symlink"
                     (= (str (site root)) (str (java.nio.file.Files/readSymbolicLink (fs/path (enabled root))))))
        (assert-true "nginx is reloaded"
                     (str/includes? (slurp (str root "/systemctl.log")) "reload nginx")))

      (add-cert! root)
      (run-make root "deploy/nginx")
      (let [conf (slurp (str (site root)))]
        (assert-true "an existing certificate switches to the TLS config"
                     (and (str/includes? conf "listen 443 ssl http2;")
                          (str/includes? conf (str "ssl_certificate " root "/cert/fullchain.pem;"))
                          (not (re-find #"@[A-Z_]+@" conf)))))))

  (with-host
    (fn [root]
      (run-make root "deploy/nginx")
      (let [before (slurp (str (site root)))]
        (fs/delete (fs/path root "systemctl.log"))
        (add-cert! root)
        (stub! root "nginx" "exit 1")
        (assert-true "a config nginx rejects fails the deploy"
                     (not (zero? (:exit (run-make root "deploy/nginx")))))
        (assert-true "the previous config is restored" (= before (slurp (str (site root)))))
        (assert-true "the previous site stays enabled" (fs/exists? (enabled root)))
        (assert-true "nginx is not reloaded" (not (fs/exists? (fs/path root "systemctl.log")))))))

  (with-host
    (fn [root]
      (stub! root "nginx" "exit 1")
      (run-make root "deploy/nginx")
      (assert-true "a rejected first install leaves nothing behind"
                   (not-any? #(fs/exists? % {:nofollow-links true})
                             [(site root) (snippet root) (enabled root)])))))

(defn- test-publish []
  (with-host
    (fn [root]
      (let [out (str root "/out")]
        (fs/create-dirs (fs/path out "a"))
        (fs/create-dirs (fs/path root "www"))
        (spit (str root "/www/stale.html") "stale")
        (assert-true "publishing an output without index.html is refused"
                     (not (zero? (:exit (run-make root "deploy/publish" (str "SITE_DIR=" out))))))
        (assert-true "a refused publish leaves the live site alone"
                     (fs/exists? (fs/path root "www/stale.html")))
        (spit (str out "/index.html") "home")
        (spit (str out "/a/index.html") "a")
        (assert-true "deploy/publish succeeds"
                     (zero? (:exit (run-make root "deploy/publish" (str "SITE_DIR=" out)))))
        (assert-true "pages are published" (= "a" (slurp (str root "/www/a/index.html"))))
        (assert-true "removed pages are deleted"
                     (not (fs/exists? (fs/path root "www/stale.html"))))))))

(defn- test-tls []
  (with-host
    (fn [root]
      ;; certbot runs before the certificate exists, and creates it.
      (stub! root "certbot" (str "echo \"$@\" > " root "/certbot.log; mkdir -p " root "/cert; touch " root "/cert/fullchain.pem"))
      (let [{:keys [exit]} (run-make root "deploy/tls")
            args (slurp (str root "/certbot.log"))]
        (assert-true "deploy/tls succeeds" (zero? exit))
        (assert-true "certbot only issues, through the webroot"
                     (and (str/includes? args "certonly --webroot")
                          (not (str/includes? args "--nginx"))))
        (assert-true "the certificate covers both domains"
                     (str/includes? args "--domain ursinia.net --domain www.ursinia.net"))
        (assert-true "deploy/tls ends on the TLS config"
                     (str/includes? (slurp (str (site root))) "listen 443 ssl http2;"))))))

(defn- test-doctor []
  (with-host
    (fn [root]
      (let [{:keys [exit out]} (run-make root "deploy/doctor" "SUDO=false")]
        (assert-true "doctor fails without passwordless sudo" (not (zero? exit)))
        (assert-true "doctor says how to fix it" (str/includes? out "NOPASSWD"))))))

(defn- git! [dir & args]
  (apply p/shell {:dir dir :out :string :err :string}
         "git" "-c" "user.name=t" "-c" "user.email=t@example.com" "-c" "commit.gpgsign=false"
         "-c" "core.hooksPath=/dev/null" args))

(defn- test-pull []
  (with-host
    (fn [root]
      (let [origin (str root "/origin")
            checkout (str root "/srv/ursinia")
            pull #(run-make root "deploy/pull" (str "REPO_URL=" origin) (str "DEPLOY_DIR=" checkout))
            commit! (fn [text]
                      (spit (str origin "/f") text)
                      (git! origin "add" "f")
                      (git! origin "commit" "-qm" text))]
        (fs/create-dirs origin)
        (git! origin "init" "-qb" "main")
        (commit! "one")
        (assert-true "deploy/pull clones a missing checkout"
                     (and (zero? (:exit (pull))) (= "one" (slurp (str checkout "/f")))))
        (commit! "two")
        (spit (str checkout "/f") "local edit")
        (assert-true "deploy/pull resets an existing checkout to origin"
                     (and (zero? (:exit (pull))) (= "two" (slurp (str checkout "/f")))))))))

(run! deref (mapv #(future (%)) [test-nginx test-publish test-tls test-doctor test-pull]))
(println (str "Deploy tests: " @passes " passed, " @failures " failed"))
(System/exit (if (zero? @failures) 0 1))
