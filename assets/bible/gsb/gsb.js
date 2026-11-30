// Greek Source Bible study edition (/bible/versions/gsb/study/ and its
// per-book pages /bible/versions/gsb/study/<book>/): page options,
// per-word lookup and color modes. The page is complete without this file; it
// only adds markup to a verse when the reader points at, taps or tabs to it.
// Data comes from /bible/versions/gsb/data/ (written by scripts/gsb-site.scm from the GSB database).
(function () {
  "use strict";
  var DATA = "/bible/versions/gsb/data/";
  var STUDY = "/bible/versions/gsb/study/";
  var KEY = "gsb-options";
  var body = document.body;
  var cache = {};

  function get(url, parse) {
    if (!cache[url]) {
      cache[url] = fetch(url)
        .then(function (r) {
          if (!r.ok) throw new Error(url + ": HTTP " + r.status);
          return r.text();
        })
        .then(parse);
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
  // Greek table rows: ref n pre word post lemma strong morph flags.
  function table(file) {
    return get(DATA + file + ".tsv", function (t) {
      var m = new Map();
      rows(t).forEach(function (r) {
        if (!m.has(r[0])) m.set(r[0], []);
        m.get(r[0]).push(r);
      });
      return m;
    });
  }
  function strongs() {
    return get(DATA + "strongs.tsv", function (t) {
      var m = new Map();
      rows(t).forEach(function (r) {
        m.set(r[0], r);
      });
      return m;
    });
  }
  // Audio (Imperial Koine, made by make gsb/audio), per book: a word or lemma
  // as printed -> [ipa, file]. Missing data (an older build, a book with none)
  // only hides the play buttons.
  function pronunciations(file) {
    return get(DATA + "audio/" + file + ".tsv", function (t) {
      var m = new Map();
      rows(t).forEach(function (r) {
        m.set(r[0].normalize("NFC"), [r[1], r[2]]);
      });
      return m;
    }).catch(function () {
      return new Map();
    });
  }
  var AUDIO = "/assets/bible/gsb/audio/word/";
  // One Audio element per file, made (and loading) as soon as a popup shows
  // its button, so a click plays at once. Files are about 4 kB; the oldest
  // are dropped past SOUNDS_MAX.
  var sounds = new Map();
  var SOUNDS_MAX = 200;
  var playing = null;
  function sound(file) {
    var a = sounds.get(file);
    if (!a) {
      a = new Audio(AUDIO + file);
      a.preload = "auto";
      sounds.set(file, a);
      if (sounds.size > SOUNDS_MAX) sounds.delete(sounds.keys().next().value);
    }
    return a;
  }
  function play(file) {
    stopVerse(); // a word played on its own ends a verse being played
    if (playing) playing.pause();
    playing = sound(file);
    playing.currentTime = 0;
    return playing.play().catch(function () {
      /* blocked or missing: nothing to do */
    });
  }

  // Robinson parsing codes (gsb/sources/nestle1904/parsing.txt) spelled out:
  // "V-AAI-3S" -> "verb, aorist active indicative, 3rd person singular".
  // null for a code it cannot read, which is then shown alone.
  var PARSE = {
    whole: {
      ADV: "adverb",
      CONJ: "conjunction",
      COND: "conditional particle",
      PRT: "particle",
      PREP: "preposition",
      INJ: "interjection",
      ARAM: "Aramaic word",
      HEB: "Hebrew word",
      "N-PRI": "proper noun, indeclinable",
      "A-NUI": "numeral, indeclinable",
      "N-LI": "letter, indeclinable",
      "N-OI": "noun, indeclinable",
    },
    pos: {
      N: "noun",
      A: "adjective",
      T: "article",
      V: "verb",
      P: "personal pronoun",
      R: "relative pronoun",
      C: "reciprocal pronoun",
      D: "demonstrative pronoun",
      K: "correlative pronoun",
      I: "interrogative pronoun",
      X: "indefinite pronoun",
      Q: "correlative or interrogative pronoun",
      F: "reflexive pronoun",
      S: "possessive pronoun",
    },
    kase: {
      N: "nominative",
      V: "vocative",
      G: "genitive",
      D: "dative",
      A: "accusative",
    },
    number: { S: "singular", P: "plural" },
    gender: { M: "masculine", F: "feminine", N: "neuter" },
    person: { 1: "1st person", 2: "2nd person", 3: "3rd person" },
    tense: {
      P: "present",
      I: "imperfect",
      F: "future",
      A: "aorist",
      R: "perfect",
      L: "pluperfect",
      X: "no tense stated",
    },
    voice: {
      A: "active",
      M: "middle",
      P: "passive",
      E: "middle or passive",
      D: "middle deponent",
      O: "passive deponent",
      N: "middle or passive deponent",
      Q: "impersonal active",
      X: "no voice stated",
    },
    mood: {
      I: "indicative",
      S: "subjunctive",
      O: "optative",
      M: "imperative",
      N: "infinitive",
      P: "participle",
      R: "imperative participle",
    },
    suffix: {
      S: "superlative",
      C: "comparative",
      ABB: "abbreviated",
      I: "interrogative",
      N: "negative",
      ATT: "Attic form",
      P: "particle attached",
      K: "crasis",
      M: "middle significance",
      T: "transitive",
      A: "Aeolic form",
      AP: "apocopated form",
      IRR: "irregular form",
    },
  };
  function parsing(code) {
    if (!code) return null;
    if (PARSE.whole[code]) return PARSE.whole[code];
    var parts = code.split("-");
    var head = parts.shift();
    var out = [];
    // ADV-I, PRT-N, CONJ-N: a word class with a suffix
    if (PARSE.whole[head]) {
      out.push(PARSE.whole[head]);
    } else {
      var pos = PARSE.pos[head];
      var body = parts.shift();
      if (!pos || !body) return null;
      out.push(pos);
      var m;
      if (head === "V") {
        // tense (2 = second aorist etc.) voice mood, then person number or
        // case number gender
        m = /^(2?)([A-Z])([A-Z])([A-Z])$/.exec(body);
        if (!m || !PARSE.tense[m[2]] || !PARSE.voice[m[3]] || !PARSE.mood[m[4]])
          return null;
        out.push(
          (m[1] ? "second " : "") +
            PARSE.tense[m[2]] +
            " " +
            PARSE.voice[m[3]] +
            " " +
            PARSE.mood[m[4]],
        );
        var form = parts[0];
        if (form && /^[123][SP]$/.test(form)) {
          out.push(PARSE.person[form[0]] + " " + PARSE.number[form[1]]);
          parts.shift();
        } else if (form && /^[NVGDA][SP][MFN]$/.test(form)) {
          out.push(
            PARSE.kase[form[0]] +
              " " +
              PARSE.number[form[1]] +
              " " +
              PARSE.gender[form[2]],
          );
          parts.shift();
        }
      } else if (head === "S") {
        // possessor's person and number, then the possessed word's case
        // number gender
        m = /^([123])([SP])([NVGDA])([SP])([MFN])$/.exec(body);
        if (!m) return null;
        out.push(
          PARSE.person[m[1]] + " " + PARSE.number[m[2]] + " possessor",
          PARSE.kase[m[3]] +
            " " +
            PARSE.number[m[4]] +
            " " +
            PARSE.gender[m[5]],
        );
      } else {
        // [person] case number [gender]
        m = /^([123]?)([NVGDA])([SP])([MFN]?)$/.exec(body);
        if (!m) return null;
        out.push(
          [
            m[1] && PARSE.person[m[1]],
            PARSE.kase[m[2]],
            PARSE.number[m[3]],
            m[4] && PARSE.gender[m[4]],
          ]
            .filter(Boolean)
            .join(" "),
        );
      }
    }
    for (var i = 0; i < parts.length; i++) {
      var s = PARSE.suffix[parts[i]];
      if (!s) return null;
      out.push(s);
    }
    return out.join(", ");
  }
  function glosses() {
    return get(DATA + "glosses.json", JSON.parse);
  }
  function translation(file) {
    return get(DATA + "translation/" + file + ".json", JSON.parse);
  }
  function el(tag, cls, text) {
    var e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text != null) e.textContent = text;
    return e;
  }

  // ---- Options --------------------------------------------------------------

  var opts = { layer: "both", color: "none" };
  try {
    var saved = JSON.parse(localStorage.getItem(KEY) || "{}");
    if (saved.layer) opts.layer = saved.layer;
    if (saved.color) opts.color = saved.color;
  } catch (e) {
    /* storage blocked: defaults */
  }
  function apply() {
    body.classList.toggle("hide-l", opts.layer === "readable");
    body.classList.toggle("hide-r", opts.layer === "literal");
    ["align", "clause", "pos", "tr"].forEach(function (c) {
      body.classList.toggle("c-" + c, opts.color === c);
    });
    if (opts.color !== "none") observeAll();
  }
  var form = document.getElementById("options");
  if (form) {
    form.hidden = false;
    form.layer.value = opts.layer;
    form.color.value = opts.color;
    form.addEventListener("change", function () {
      opts.layer = form.layer.value;
      opts.color = form.color.value;
      try {
        localStorage.setItem(KEY, JSON.stringify(opts));
      } catch (e) {
        /* not persisted */
      }
      apply();
    });
    // Book and chapter pickers. Each book has its own page: choosing a book
    // opens it; the chapter list is this page's book's own chapter links.
    var here = document.querySelector("#text .book");
    var links = here ? here.querySelectorAll(".chs a") : [];
    links.forEach(function (a) {
      form.chapter.add(new Option(a.textContent, a.hash.slice(1)));
    });
    form.chapter.disabled = !links.length;
    if (here) form.book.value = here.id;
    form.book.addEventListener("change", function () {
      var slug = form.book.value;
      if (slug && !(here && here.id === slug))
        location.href = STUDY + encodeURIComponent(slug) + "/";
    });
    form.chapter.addEventListener("change", function () {
      if (form.chapter.value) location.hash = form.chapter.value;
    });
  }

  // ---- Wrapping a verse into words and segments -----------------------------

  var POS = {
    N: "pn",
    V: "pv",
    A: "pa",
    T: "pt",
    PREP: "pr",
    CONJ: "pc",
    COND: "pc",
    ADV: "pd",
    PRT: "px",
    INJ: "px",
  };
  function pos(morph) {
    var p = (morph || "").split("-")[0];
    if (POS[p]) return POS[p];
    return p.length === 1 && "PRDCIXQKFS".indexOf(p) >= 0 ? "pp" : "";
  }

  function info(v) {
    var book = v.closest(".book");
    var chapter = v.parentNode.dataset.c;
    var key = chapter + "." + v.firstChild.textContent;
    return {
      file: book.dataset.f,
      key: key,
      ref: book.dataset.id + "." + key,
      t: v.classList.contains("t"),
    };
  }

  function english(p, segs, seg, trWords) {
    p.textContent = "";
    segs.forEach(function (s, i) {
      if (i) p.append(" ");
      var e = el("span", "s");
      // [Supplied] words inside a segment keep the muted supplied styling.
      s.text.split(/(\[[^\]]*\])/).forEach(function (part) {
        if (part) e.append(part[0] === "[" ? el("span", "sup", part) : part);
      });
      if (s.ns.length) {
        var first = seg[s.ns[0]];
        if (first) e.classList.add("a" + (first[0] % 8));
        if (
          s.ns.some(function (n) {
            return trWords[n];
          })
        )
          e.classList.add("tr");
      } else {
        e.classList.add("sup");
      }
      if (s.clause >= 0) e.classList.add("k" + (s.clause % 6));
      e.dataset.w = s.ns.join(" ");
      p.append(e);
    });
  }

  function wrap(v) {
    if (v._wrapped) return v._wrapped;
    var i = info(v);
    v._wrapped = Promise.all([
      table(i.file),
      i.t ? translation(i.file) : null,
    ]).then(function (res) {
      var words = res[0].get(i.ref);
      if (!words) return;
      var tv = res[1] && res[1][i.key];
      var seg = {}; // word n -> [segment index, clause, sense]
      if (tv) {
        tv.l.forEach(function (s, si) {
          s[2].forEach(function (n, j) {
            // A word's first segment is its own; later ones continue it
            // ([cont n...]) and share its color and highlight.
            if (!seg[n]) seg[n] = [si, s[0], s[3][j]];
          });
        });
      }
      var trWords = {};
      var g = v.querySelector("p[lang=grc]");
      g.textContent = "";
      words.forEach(function (r, k) {
        if (k) g.append(" ");
        if (r[2]) g.append(r[2]);
        var w = el("span", "w", r[3]);
        var cls = pos(r[7]);
        if (cls) w.classList.add(cls);
        if (r[8].split(",").indexOf("tr") >= 0) {
          w.classList.add("tr");
          trWords[r[1]] = true;
        }
        var s = seg[r[1]];
        if (s) {
          w.classList.add("a" + (s[0] % 8));
          if (s[1] >= 0) w.classList.add("k" + (s[1] % 6));
        }
        w.tabIndex = 0;
        w.dataset.n = r[1];
        w._row = r;
        w._sense = s && s[2];
        g.append(w);
        if (r[4]) g.append(r[4]);
      });
      if (tv) {
        english(
          v.querySelector(".e .l"),
          tv.l.map(function (s) {
            return { text: s[1], ns: s[2], clause: s[0] };
          }),
          seg,
          trWords,
        );
        if (tv.r) {
          english(
            v.querySelector(".e .r"),
            tv.r.map(function (s) {
              return { text: s[0], ns: s[1], clause: -1 };
            }),
            seg,
            trWords,
          );
        }
      }
    });
    v._wrapped.catch(function (err) {
      v._wrapped = null;
      console.warn("gsb:", err);
    });
    return v._wrapped;
  }

  // ---- Highlighting counterparts --------------------------------------------

  // Marks the pointed-at word or segment, every Greek word that shares its
  // literal segment, and the English segments (both layers) those words map to.
  function highlight(v, t) {
    v.querySelectorAll(".hi").forEach(function (e) {
      e.classList.remove("hi");
    });
    if (!t) return;
    t.classList.add("hi");
    var ns = {};
    function words(s) {
      return s.dataset.w ? s.dataset.w.split(" ") : [];
    }
    function add(n) {
      ns[n] = true;
    }
    if (t.classList.contains("w")) add(t.dataset.n);
    else words(t).forEach(add);
    v.querySelectorAll(".l .s").forEach(function (s) {
      if (
        words(s).some(function (n) {
          return ns[n];
        })
      )
        words(s).forEach(add);
    });
    v.querySelectorAll(".w, .s").forEach(function (e) {
      var mine = e.classList.contains("w") ? [e.dataset.n] : words(e);
      if (
        mine.some(function (n) {
          return ns[n];
        })
      )
        e.classList.add("hi");
    });
  }

  // ---- Word popup -----------------------------------------------------------

  var pop = el("span", "pop");
  pop.setAttribute("role", "dialog");
  pop.setAttribute("aria-label", "Word details");
  var popWord = null;
  var pinned = false;

  function hide() {
    pop.remove();
    popWord = null;
    pinned = false;
  }

  function line(parent, cls, text) {
    var e = el("span", cls, text);
    parent.append(e);
    return e;
  }

  function show(w, pin) {
    pinned = pin;
    if (popWord === w) return;
    popWord = w;
    var book = w.closest(".book");
    Promise.all([
      strongs(),
      glosses(),
      book ? pronunciations(book.dataset.f) : new Map(),
    ]).then(function (d) {
      if (popWord !== w) return;
      var r = w._row;
      var lemma = (r[5] || "").normalize("NFC");
      var strong = r[6];
      var num = strong ? String(Number(strong.slice(1))) : "";
      var lex = strong && d[0].get(strong);
      var senses = d[1][lemma] || [];
      pop.textContent = "";
      var head = line(pop, "pw");
      head.append(el("b", null, r[3]));
      if (lemma) head.append(" ", el("span", null, "· " + lemma));
      head.lang = "grc";
      // Play buttons: the word as printed, then its lemma when that sounds
      // different (another file).
      var sayWord = d[2].get(r[3].normalize("NFC"));
      var sayLemma = lemma && d[2].get(lemma);
      if (sayLemma && sayWord && sayLemma[1] === sayWord[1]) sayLemma = null;
      if (sayWord || sayLemma) {
        var listen = line(pop, "say", "");
        [
          [sayWord, r[3], "the word as printed"],
          [sayLemma, lemma, "the dictionary form"],
        ].forEach(function (x) {
          if (!x[0]) return;
          sound(x[0][1]); // start loading now
          var b = el("button", null, "▶ " + x[1]);
          b.lang = "grc";
          b.type = "button";
          b.setAttribute(
            "aria-label",
            "Listen to " + x[1] + ", " + x[2] + ", in Koine Greek",
          );
          b.title =
            "Listen to " +
            x[2] +
            " as it sounded in Koine Greek (about the 1st century AD)";
          b.addEventListener("click", function () {
            play(x[0][1]);
          });
          listen.append(b, " ", el("span", "ipa", "/" + x[0][0] + "/"), " ");
        });
      }
      var facts = [strong, r[7]].filter(Boolean).join(" · ");
      if (facts) line(pop, null, facts);
      var parsed = parsing(r[7]);
      if (parsed) line(pop, "parse", parsed);
      if (lex && lex[3]) line(pop, null, "Gloss: " + lex[3]);
      senses.forEach(function (s) {
        var e = line(pop, null, "");
        e.append(
          el("b", null, s[1][0] || "(not rendered)"),
          " (" + s[0] + (s[0] === w._sense ? ", used here" : "") + ") " + s[2],
        );
      });
      var refs = line(pop, null, "");
      if (senses.length) {
        var c = el("a", null, "Concordance entry");
        c.href = STUDY + "concordance/#lemma-" + lemma;
        refs.append(c);
      }
      if (lemma) {
        // every verse with this lemma (study/search/)
        var u = el("a", null, "Every use");
        u.href = STUDY + "search/?kind=lemma&q=" + encodeURIComponent(lemma);
        if (refs.firstChild) refs.append(" · ");
        refs.append(u);
      }
      if (!refs.firstChild) refs.remove();
      var flags = r[8].split(",").filter(Boolean);
      if (flags.indexOf("tr") >= 0)
        line(
          pop,
          null,
          "Restored Textus Receptus reading (not in Nestle 1904).",
        );
      else if (flags.length) line(pop, null, "Flags: " + flags.join(", "));
      if (num) {
        var links = line(pop, null, "");
        var blb = el("a", null, "Blue Letter Bible");
        blb.href =
          "https://www.blueletterbible.org/lexicon/g" + num + "/kjv/tr/0-1/";
        var bh = el("a", null, "Bible Hub");
        bh.href = "https://biblehub.com/greek/" + num + ".htm";
        links.append(blb, " · ", bh);
      }
      body.append(pop);
      place();
    });
  }

  // The popup sits in <body>, fixed to the viewport, so opening it never moves
  // the text. Below the word, or above it when there is no room below.
  function place() {
    if (!popWord || !pop.parentNode) return;
    var r = popWord.getBoundingClientRect();
    var below = r.bottom + 4;
    var top =
      below + pop.offsetHeight > window.innerHeight && r.top > pop.offsetHeight
        ? r.top - pop.offsetHeight - 4
        : below;
    pop.style.top = top + "px";
    pop.style.left =
      Math.max(4, Math.min(r.left, window.innerWidth - pop.offsetWidth - 4)) +
      "px";
  }
  window.addEventListener("scroll", place, { passive: true });
  window.addEventListener("resize", place);

  // ---- Events ---------------------------------------------------------------

  function verseOf(t) {
    var v = t.closest && t.closest("#text .v");
    return v || null;
  }

  document.addEventListener("pointerover", function (e) {
    var v = verseOf(e.target);
    if (!v) return;
    wrap(v);
    highlight(v, e.target.closest(".w, .s"));
    if (
      e.pointerType === "mouse" &&
      e.target.classList.contains("w") &&
      !pinned
    )
      show(e.target, false);
  });

  document.addEventListener("pointerout", function (e) {
    if (!popWord || pinned) return;
    var v = popWord.closest(".v");
    var to = e.relatedTarget;
    if (!to || !(v.contains(to) || pop.contains(to))) hide();
  });

  document.addEventListener("focusin", function (e) {
    var v = verseOf(e.target);
    if (pop.contains(e.target)) return;
    if (!v) {
      hide();
      return;
    }
    if (e.target === quiet) {
      quiet = null;
      highlight(v, e.target);
      return;
    }
    var p = wrap(v);
    if (e.target.classList.contains("w")) {
      highlight(v, e.target);
      show(e.target, true);
    } else if (p) {
      hide();
    }
  });

  // Any <button data-audio="file.mp3"> on a GSB page plays that word
  // (study/listen/).
  document.addEventListener("click", function (e) {
    var b = e.target.closest && e.target.closest("button[data-audio]");
    if (b) play(b.dataset.audio);
  });

  document.addEventListener("click", function (e) {
    if (pop.contains(e.target)) return;
    var v = verseOf(e.target);
    if (!v) {
      hide();
      return;
    }
    if (e.target.classList.contains("w")) {
      show(e.target, true);
      return;
    }
    // A tap on a verse not yet split into words: split it, then open the word
    // that was under the finger.
    var x = e.clientX;
    var y = e.clientY;
    var p = wrap(v);
    if (p) {
      p.then(function () {
        var t = document.elementFromPoint(x, y);
        if (t && t.classList.contains("w")) {
          highlight(v, t);
          show(t, true);
        }
      });
    }
  });

  // The popup is at the end of <body>, so Tab is routed by hand: word -> the
  // popup's buttons and links -> the next word.
  var quiet = null; // a word to focus without reopening its popup
  function nextWord(w) {
    for (var n = w.nextElementSibling; n; n = n.nextElementSibling)
      if (n.classList.contains("w")) return n;
    return null;
  }
  document.addEventListener("keydown", function (e) {
    if (!popWord) return;
    if (e.key === "Escape") {
      popWord.focus(); // focus first: the focusin it fires sees the same word and is a no-op
      hide();
      return;
    }
    if (e.key !== "Tab" || !pop.parentNode) return;
    var links = pop.querySelectorAll("a, button");
    var at = document.activeElement;
    if (at === popWord && !e.shiftKey && links.length) {
      e.preventDefault();
      links[0].focus();
    } else if (at === links[0] && e.shiftKey) {
      e.preventDefault();
      popWord.focus();
    } else if (at === links[links.length - 1] && !e.shiftKey) {
      e.preventDefault();
      var w = popWord;
      var next = nextWord(w);
      hide();
      if (!next) quiet = w;
      (next || w).focus();
    }
  });

  // ---- Verse playback: each Septuagint word in turn ------------------------

  // A ▶ under each Old Testament verse number plays the verse's words as
  // printed, one after another, marking the word being said. A second click,
  // or playing another verse, stops it. Words with no audio (Swete's
  // unaccented capitals, numerals) are skipped.
  var GAP = 120; // ms between words
  var verseRun = null;
  function stopVerse() {
    var run = verseRun;
    if (!run) return;
    verseRun = null;
    run.stopped = true;
    if (playing) playing.pause();
    run.v.querySelectorAll(".w.speaking").forEach(function (e) {
      e.classList.remove("speaking");
    });
    run.btn.textContent = "▶";
    run.btn.setAttribute("aria-label", "Listen to this verse in Koine Greek");
  }
  function playVerse(v, btn) {
    var again = verseRun && verseRun.v === v;
    stopVerse();
    if (again) return;
    var run = { v: v, btn: btn, stopped: false };
    verseRun = run;
    btn.textContent = "■";
    btn.setAttribute("aria-label", "Stop");
    var file = info(v).file;
    Promise.all([wrap(v), pronunciations(file)]).then(function (d) {
      if (run.stopped) return;
      var say = d[1];
      var queue = [];
      v.querySelectorAll("p[lang=grc] .w").forEach(function (w) {
        var s = w._row && say.get(w._row[3].normalize("NFC"));
        if (s) queue.push([w, s[1]]);
      });
      queue.forEach(function (q) {
        sound(q[1]); // start loading every word now
      });
      var i = 0;
      function next() {
        if (run.stopped) return;
        if (i > 0) queue[i - 1][0].classList.remove("speaking");
        if (i >= queue.length) {
          stopVerse();
          return;
        }
        var q = queue[i++];
        q[0].classList.add("speaking");
        var a = sound(q[1]);
        if (playing && playing !== a) playing.pause();
        playing = a;
        a.currentTime = 0;
        a.onended = function () {
          if (playing === a) setTimeout(next, GAP);
        };
        a.play().catch(function () {
          next(); // missing or blocked: go on to the next word
        });
      }
      next();
    });
  }
  document.querySelectorAll("#text .book").forEach(function (book) {
    // Old Testament books are numbered 01-59 (gsb/books.tsv)
    if (!(parseInt(book.dataset.f, 10) < 60)) return;
    book.querySelectorAll(".v").forEach(function (v) {
      var b = el("button", "vplay", "▶");
      b.type = "button";
      b.setAttribute("aria-label", "Listen to this verse in Koine Greek");
      b.title = "Listen to this verse in Koine Greek, word by word";
      b.addEventListener("click", function (e) {
        e.stopPropagation(); // not a tap on the verse
        playVerse(v, b);
      });
      v.firstChild.after(b);
      v.classList.add("has-play");
    });
  });

  // ---- Color modes: split verses as they come into view ---------------------

  var observer = null;
  function observeAll() {
    if (observer || !("IntersectionObserver" in window)) return;
    observer = new IntersectionObserver(
      function (entries) {
        entries.forEach(function (en) {
          if (en.isIntersecting) {
            wrap(en.target);
            observer.unobserve(en.target);
          }
        });
      },
      { rootMargin: "300px" },
    );
    document.querySelectorAll("#text .v").forEach(function (v) {
      observer.observe(v);
    });
  }

  // ---- Links into closed <details> (notes, concordance) ---------------------

  function openTarget() {
    var id = decodeURIComponent(location.hash.slice(1));
    var t = id && document.getElementById(id);
    if (!t) return;
    var opened = false;
    for (
      var d = t.closest("details");
      d;
      d = d.parentElement && d.parentElement.closest("details")
    ) {
      if (!d.open) {
        d.open = true;
        opened = true;
      }
    }
    if (opened) t.scrollIntoView();
  }
  window.addEventListener("hashchange", openTarget);
  openTarget();
  apply();
})();
