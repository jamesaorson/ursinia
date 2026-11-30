// Greek Source Bible search (/bible/versions/gsb/study/search/): finds the
// verses with every word of a query, by Greek word, lemma or English word,
// in the static index scripts/gsb-site.scm writes to data/search/ (format
// described there). Shards and verse texts are fetched only when needed.
//
//   ?q=κητη              Greek words as printed (no accents needed)
//   ?kind=lemma&q=κῆτος  every form of a lemma (the popup's "Every use" link)
//   ?kind=english&q=sea  English words, in the chapters translated so far
(function () {
  "use strict";
  var DATA = "/bible/versions/gsb/data/search/";
  var STUDY = "/bible/versions/gsb/study/";
  var PAGE = 100; // results shown at a time
  var form = document.getElementById("search");
  var out = document.getElementById("results");
  if (!form || !out) return;
  var cache = {};

  function get(url, parse) {
    if (!cache[url]) {
      cache[url] = fetch(url).then(function (r) {
        if (r.status === 404) return null;
        if (!r.ok) throw new Error(url + ": HTTP " + r.status);
        return r.text().then(parse);
      });
    }
    return cache[url];
  }
  function rows(text) {
    return text
      .split("\n")
      .slice(1)
      .filter(Boolean)
      .map(function (l) {
        return l.split("\t");
      });
  }
  function el(tag, cls, text) {
    var e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text != null) e.textContent = text;
    return e;
  }

  // The plain form of Greek: no accents, breathings or elision marks,
  // lowercase, σ for ς. Same as plain-greek in scripts/gsb-site.scm.
  function plain(s) {
    return s
      .normalize("NFD")
      .replace(/[̀-ͯ]/g, "")
      .replace(/[’ʼ᾽']/g, "")
      .toLowerCase()
      .replace(/ς/g, "σ")
      .normalize("NFC");
  }
  var LETTERS = {
    α: "a",
    β: "b",
    γ: "g",
    δ: "d",
    ε: "e",
    ζ: "z",
    η: "h",
    θ: "q",
    ι: "i",
    κ: "k",
    λ: "l",
    μ: "m",
    ν: "n",
    ξ: "c",
    ο: "o",
    π: "p",
    ρ: "r",
    σ: "s",
    τ: "t",
    υ: "u",
    φ: "f",
    χ: "x",
    ψ: "y",
    ω: "w",
  };
  function letter(p) {
    var c = p.charAt(0);
    return LETTERS[c] || (/[a-z]/.test(c) ? c : "x");
  }
  var KIND = { greek: "g", lemma: "l", english: "e" };
  function shard(kind, p) {
    return get(DATA + KIND[kind] + "-" + letter(p) + ".json", JSON.parse).then(
      function (s) {
        return s || {};
      },
    );
  }
  // Id lists are delta-coded.
  function ids(deltas) {
    var n = 0;
    return deltas.map(function (d) {
      return (n += d);
    });
  }

  // One query word -> sorted verse ids, and a test for words to mark in the
  // verse text (null for lemmas: the text does not say which word is which
  // lemma).
  function term(kind, word) {
    var prefix = /\*$/.test(word);
    if (prefix) word = word.slice(0, -1);
    var p =
      kind === "english"
        ? word.toLowerCase().replace(/[^a-z]/g, "")
        : plain(word);
    if (!p) return Promise.resolve({ ids: [], mark: null });
    return shard(kind, p).then(function (s) {
      var keys;
      if (prefix) {
        keys = Object.keys(s).filter(function (k) {
          return (kind === "lemma" ? plain(k) : k).indexOf(p) === 0;
        });
      } else if (kind === "lemma") {
        var exact = word.normalize("NFC");
        keys = s[exact]
          ? [exact]
          : Object.keys(s).filter(function (k) {
              return plain(k) === p;
            });
      } else {
        keys = s[p] ? [p] : [];
      }
      var set = new Set();
      keys.forEach(function (k) {
        ids(s[k]).forEach(function (i) {
          set.add(i);
        });
      });
      return {
        ids: Array.from(set).sort(function (a, b) {
          return a - b;
        }),
        keys: keys,
        mark:
          kind === "lemma"
            ? null
            : function (token) {
                var t =
                  kind === "english"
                    ? token.toLowerCase().replace(/[^a-z]/g, "")
                    : plain(token).replace(/[^Ͱ-Ͽἀ-῿]/g, "");
                return prefix ? t.indexOf(p) === 0 && t.length > 0 : t === p;
              },
      };
    });
  }

  function intersect(lists) {
    if (!lists.length) return [];
    return lists.slice(1).reduce(function (acc, l) {
      var s = new Set(l);
      return acc.filter(function (i) {
        return s.has(i);
      });
    }, lists[0]);
  }

  var verses = function () {
    return get(DATA + "verses.tsv", function (t) {
      var m = new Map();
      rows(t).forEach(function (r) {
        m.set(Number(r[0]), r);
      });
      return m;
    });
  };
  var books = function () {
    return get(DATA + "books.tsv", function (t) {
      var m = new Map();
      rows(t).forEach(function (r) {
        m.set(r[0], { slug: r[1], name: r[2], file: r[3] });
      });
      return m;
    });
  };
  function texts(file) {
    return get(DATA + "text/" + file + ".tsv", function (t) {
      var m = new Map();
      rows(t).forEach(function (r) {
        m.set(Number(r[0]), r);
      });
      return m;
    });
  }

  // TEXT as nodes, the words MARKS match in <mark>.
  function marked(text, marks) {
    var f = document.createDocumentFragment();
    text.split(/(\s+)/).forEach(function (tok) {
      if (
        /\S/.test(tok) &&
        marks.some(function (m) {
          return m(tok);
        })
      )
        f.append(el("mark", null, tok));
      else f.append(tok);
    });
    return f;
  }

  function show(found, marks, vs, bs, from) {
    var list = out.querySelector("ol") || out.appendChild(el("ol", "hits"));
    var more = out.querySelector(".more");
    if (more) more.remove();
    var page = found.slice(from, from + PAGE);
    var files = Array.from(
      new Set(
        page.map(function (id) {
          return bs.get(vs.get(id)[1]).file;
        }),
      ),
    );
    return Promise.all(files.map(texts)).then(function (ts) {
      var byFile = {};
      files.forEach(function (f, i) {
        byFile[f] = ts[i] || new Map();
      });
      page.forEach(function (id) {
        var v = vs.get(id);
        var b = bs.get(v[1]);
        var li = el("li");
        var a = el("a", null, b.name + " " + v[2] + ":" + v[3]);
        a.href =
          STUDY +
          b.slug +
          "/#" +
          b.slug +
          "-" +
          v[2].toLowerCase() +
          "-" +
          v[3];
        li.append(a);
        var t = byFile[b.file].get(id);
        if (t) {
          var g = el("p", "g");
          g.lang = "grc";
          g.append(marked(t[1], marks.greek));
          li.append(g);
          if (t[2]) {
            var e = el("p", "en");
            e.append(marked(t[2], marks.english));
            li.append(e);
          }
        }
        list.append(li);
      });
      if (from + PAGE < found.length) {
        var b = el(
          "button",
          "more",
          "Show " + Math.min(PAGE, found.length - from - PAGE) + " more",
        );
        b.type = "button";
        b.addEventListener("click", function () {
          show(found, marks, vs, bs, from + PAGE);
        });
        out.append(b);
      }
    });
  }

  function run(kind, q) {
    out.textContent = "";
    var words = q.split(/\s+/).filter(Boolean);
    if (!words.length) return;
    var status = out.appendChild(el("p", "status", "Searching…"));
    Promise.all([
      verses(),
      books(),
      Promise.all(
        words.map(function (w) {
          return term(kind, w);
        }),
      ),
    ])
      .then(function (d) {
        var vs = d[0];
        var bs = d[1];
        var terms = d[2];
        var found = intersect(
          terms.map(function (t) {
            return t.ids;
          }),
        );
        var marks = { greek: [], english: [] };
        terms.forEach(function (t) {
          if (t.mark)
            marks[kind === "english" ? "english" : "greek"].push(t.mark);
        });
        var counts = new Map();
        found.forEach(function (id) {
          var b = vs.get(id)[1];
          counts.set(b, (counts.get(b) || 0) + 1);
        });
        status.textContent =
          found.length === 0
            ? "No verse has " + (words.length > 1 ? "all of these." : "this.")
            : found.length.toLocaleString("en") +
              (found.length === 1 ? " verse" : " verses") +
              " in " +
              counts.size +
              (counts.size === 1 ? " book" : " books") +
              ": " +
              Array.from(counts)
                .map(function (c) {
                  return bs.get(c[0]).name + " " + c[1];
                })
                .join(", ") +
              ".";
        if (kind === "lemma") {
          var lemmas = [].concat.apply(
            [],
            terms.map(function (t) {
              return t.keys;
            }),
          );
          if (lemmas.length)
            out.insertBefore(
              el("p", "lemmas", "Lemmas: " + lemmas.join(", ")),
              status.nextSibling,
            );
        }
        if (found.length) return show(found, marks, vs, bs, 0);
      })
      .catch(function (e) {
        status.textContent = "Search failed: " + e.message;
      });
  }

  function fromUrl() {
    var u = new URLSearchParams(location.search);
    var kind = u.get("kind");
    var q = u.get("q") || "";
    if (u.get("lemma")) {
      kind = "lemma";
      q = u.get("lemma");
    }
    if (!KIND[kind]) kind = /[a-z]/i.test(q) ? "english" : "greek";
    form.kind.value = kind;
    form.q.value = q;
    form.q.lang = kind === "english" ? "en" : "grc";
    run(kind, q);
  }

  form.addEventListener("submit", function (e) {
    e.preventDefault();
    var kind = form.kind.value;
    var q = form.q.value.trim();
    history.pushState(
      null,
      "",
      "?kind=" + kind + "&q=" + encodeURIComponent(q),
    );
    form.q.lang = kind === "english" ? "en" : "grc";
    run(kind, q);
  });
  form.kind.addEventListener("change", function () {
    form.q.lang = form.kind.value === "english" ? "en" : "grc";
    form.q.placeholder =
      form.kind.value === "english" ? "sea monster" : "κῆτος";
  });
  window.addEventListener("popstate", fromUrl);
  fromUrl();
})();
