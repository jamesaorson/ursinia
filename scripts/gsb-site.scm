;; Copyright (C) 2026
;;
;; Render the Greek Source Bible pages from the GSB database (built by
;; `make gsb/db`, scripts/gsb-db.scm; schema gsb/schema.sql) into wwwroot/.
;; Nothing under gsb/ is read here: everything published comes out of the
;; database, which is the proof that the database holds all of it.
;;
;;   wwwroot/bible/versions/gsb/index.html        landing page
;;   wwwroot/bible/versions/gsb/text/index.html   the English as a reading text
;;   wwwroot/bible/versions/gsb/study/index.html  the study edition's index: books,
;;     progress, introduction; forwards old /study/#<verse> links to the book page
;;   wwwroot/bible/versions/gsb/study/<slug>/index.html  one book, Greek and English side by side
;;   wwwroot/bible/versions/gsb/study/concordance/index.html  every gloss with its reasoning
;;   wwwroot/bible/versions/gsb/study/search/index.html  search by lemma, Greek or English (index in data/search/)
;;   wwwroot/bible/versions/gsb/study/listen/index.html  the audio's sound rules with real words
;;   wwwroot/bible/versions/gsb/data/index.html   the dataset page; beside it
;;     schema.sql, and the files the study pages' script loads on demand
;;     (NN-<id>.tsv, strongs.tsv, glosses.json, audio/NN-<id>.tsv,
;;     translation/NN-<id>.json)
;;
;; A study page is plain text per verse; assets/bible/gsb/gsb.js adds
;; per-word markup on demand. Output is deterministic and unchanged files are
;; left alone. A book page records the hash of what it was made from (its
;; rows in the database and this renderer) and is skipped, with its data
;; files, while that is unchanged. Invoked through ./scripts/gsb-site.sh (make gsb/site).

(use-modules (scripts lib gsb)
             (scripts lib gsb-db)
             (scripts lib md)
             (scripts lib dirs)
             (ice-9 format)
             (ice-9 ftw)
             (ice-9 match)
             (ice-9 rdelim)
             (ice-9 regex)
             (ice-9 textual-ports)
             (srfi srfi-1)
             (srfi srfi-13))

(fluid-set! %default-port-encoding "UTF-8")

(define %out "wwwroot/bible/versions/gsb")
(define %db "build/gsb/gsb.sqlite")                       ; built by make gsb/db
(define %gz (string-append %out "/data/gsb.sqlite.gz"))   ; always published
(define %plain (string-append %out "/data/gsb.sqlite"))   ; published while small enough (Makefile)
(define %study "/bible/versions/gsb/study/")
;; Word and lemma audio (make gsb/audio): static files served at /assets/bible/gsb/audio/word/.
(define %audio "assets/bible/gsb/audio/word/")

(define (usage port)
  (format port "Usage: ./scripts/gsb-site.sh [-h|--help]~%~%")
  (format port "Render the Greek Source Bible pages into ~a/ from the database~%" %out)
  (format port "~a (run `make gsb/db` first):~%" %db)
  (format port "  index.html                landing page with the download~%")
  (format port "  text/index.html           the English as a reading text~%")
  (format port "  study/index.html          the study edition's book list and introduction~%")
  (format port "  study/<book>/index.html   one book: Greek and English side by side, word lookup, notes~%")
  (format port "  study/concordance/        every gloss with its reasoning~%")
  (format port "  data/                     the dataset page, schema.sql and the study pages' data~%~%")
  (format port "Normally run as `make gsb/site` (part of `make render`).~%"))

;;; ---------------------------------------------------------------------------
;;; Small helpers
;;; ---------------------------------------------------------------------------

(define (esc s)
  (if (string-index s (char-set #\& #\< #\> #\"))
      (string-concatenate
       (map (lambda (c)
              (case c
                ((#\&) "&amp;") ((#\<) "&lt;") ((#\>) "&gt;") ((#\") "&quot;")
                (else (string c))))
            (string->list s)))
      s))

(define (md s)
  (call-with-output-string
    (lambda (port)
      (md->html (open-input-string s) port #f
                #:add-heading-anchors? #f #:scripture-links? #f #:confession-links? #f))))

(define (emit path text)
  (let ((r (write-if-changed path text #f)))
    (when (eq? r 'wrote) (format #t "GSB: ~a~%" path))))

(define (slurp path) (call-with-input-file path get-string-all))

(define (q sql) (sql-query %db sql))

(define (num n)
  "N with thousands separators: 12,345."
  (let loop ((s (number->string n)))
    (if (<= (string-length s) 3) s
        (string-append (loop (substring s 0 (- (string-length s) 3))) "," (substring s (- (string-length s) 3))))))

(define (megabytes path)
  (format #f "~,1f MB" (/ (stat:size (stat path)) 1048576.0)))

(define (group-by key rows)
  "Hash KEY(row) -> rows in order."
  (let ((h (make-hash-table)))
    (for-each (lambda (r) (hash-set! h (key r) (cons r (hash-ref h (key r) '())))) (reverse rows))
    h))

;;; ---------------------------------------------------------------------------
;;; Loading from the database
;;; ---------------------------------------------------------------------------

;; A book: alist with the books columns as symbols, plus
;;   verses: list of (ref chapter verse swete . words), printed order; SWETE
;;           is Swete's own "chapter:verse" or ""; a word is
;;           (n pre word post lemma strong morph flags), flags a list. The
;;           words are loaded only for a book being rendered (with-words).
(define (load-books)
  (let ((verses (group-by car (q "SELECT book, ref, chapter, verse, ifnull(swete_ref,'') FROM verses ORDER BY id"))))
    (map (match-lambda
           ((nn id english greek testament deutero role notes chapters slug)
            `((nn . ,nn) (id . ,id) (english . ,english) (greek . ,greek) (testament . ,testament)
              (deuterocanonical . ,(if (string=? deutero "1") "yes" "no")) (role . ,role) (notes . ,notes)
              (chapters . ,chapters) (slug . ,slug)
              (verses . ,(map (match-lambda ((_ ref chapter verse swete) (list ref chapter verse swete)))
                              (hash-ref verses id '()))))))
         (q "SELECT nn, id, english, greek, testament, deuterocanonical, role, ifnull(notes,''), ifnull(chapters,''), slug
             FROM books ORDER BY ord"))))

(define (sql-text s) (string-append "'" (regexp-substitute/global #f "'" s 'pre "''" 'post) "'"))

;; The rows of the verses whose ref begins with "<id>." (the key's range).
(define* (ref-range id #:optional (column "ref"))
  (format #f "~a >= ~a AND ~a < ~a" column (sql-text (string-append id ".")) column (sql-text (string-append id "/"))))

(define (with-words book)
  "BOOK with every verse's words."
  (let ((words (group-by car (q (string-append
                                 "SELECT w.ref, w.n, ifnull(w.pre,''), w.word, ifnull(w.post,''), ifnull(w.lemma,''),
                                         ifnull(w.strong,''), ifnull(w.morph,''),
                                         ifnull((SELECT group_concat(value, ',') FROM json_each(w.flags)), '')
                                  FROM words w WHERE " (ref-range (book-field book 'id) "w.ref")
                                  " ORDER BY w.ref, w.n")))))
    (map (lambda (p)
           (if (eq? (car p) 'verses)
               (cons 'verses
                     (map (lambda (v)
                            (append (list-head v 4)
                                    (map (match-lambda
                                           ((_ n pre word post lemma strong morph flags)
                                            (list (string->number n) pre word post lemma strong morph
                                                  (if (string-null? flags) '() (string-split flags #\,)))))
                                         (hash-ref words (car v) '()))))
                          (cdr p)))
               p))
         book)))

(define (book-field book field) (or (assq-ref book field) ""))
(define (book-stem book) (string-append (book-field book 'nn) "-" (book-field book 'id)))
(define (book-verses book) (assq-ref book 'verses))
(define v-ref car)
(define v-chapter cadr)
(define v-verse caddr)
(define (v-swete v) (cadddr v))
(define (v-words v) (cddddr v))

;; Translation of one book (its id): hash ref -> alist status literal readable
;; segs (literal segments) rsegs (aligned readable segments or '()). A
;; segment is (clause text refs) with REFS a list of (n cont? sense).
(define (load-translation id)
  (let ((table (make-hash-table))
        (words (group-by (lambda (r) (string-append (first r) " " (second r) " " (third r)))
                         (q (string-append "SELECT ref, layer, seg, n, cont, ifnull(sense,'') FROM translation_words WHERE "
                                           (ref-range id) " ORDER BY ref, layer, seg, pos"))))
        (segs (group-by (lambda (r) (string-append (first r) " " (second r)))
                        (q (string-append "SELECT ref, layer, seg, ifnull(clause,-1), text FROM translation_segments WHERE "
                                          (ref-range id) " ORDER BY ref, layer, seg")))))
    (define (segments ref layer)
      (map (match-lambda
             ((_ _ seg clause text)
              (list (string->number clause) text
                    (map (match-lambda ((_ _ _ n cont sense) (list (string->number n) (string=? cont "1") sense)))
                         (hash-ref words (string-append ref " " layer " " seg) '())))))
           (hash-ref segs (string-append ref " " layer) '())))
    (for-each (match-lambda
                ((ref status literal readable)
                 (hash-set! table ref `((status . ,status) (literal . ,literal) (readable . ,readable)
                                        (segs . ,(segments ref "literal")) (rsegs . ,(segments ref "readable"))))))
              (q (string-append "SELECT l.ref, l.status, l.text, ifnull(r.text,'') FROM translation l
                  LEFT JOIN translation r ON r.ref = l.ref AND r.layer = 'readable' WHERE l.layer = 'literal' AND " (ref-range id "l.ref"))))
    table))

;; Readable English: hash ref -> text, for the reading page.
(define (load-readable)
  (let ((table (make-hash-table)))
    (for-each (match-lambda ((ref text) (hash-set! table ref text)))
              (q "SELECT ref, text FROM translation WHERE layer = 'readable'"))
    table))

;; Notes of one book: (book-notes chapter-notes verse-notes): hashes book ->
;; markdown list, "book.chapter" -> markdown list, ref -> list of (n-or-#f . markdown).
(define (load-notes id)
  (let ((rows (q (string-append "SELECT book, ifnull(chapter,''), ifnull(ref,''), ifnull(n,''), markdown FROM notes WHERE book = "
                                (sql-text id) " ORDER BY id")))
        (b (make-hash-table)) (c (make-hash-table)) (v (make-hash-table)))
    (define (push! h k x) (hash-set! h k (append (hash-ref h k '()) (list x))))
    (for-each (match-lambda
                ((book "" "" _ text) (push! b book text))
                ((book chapter "" _ text) (push! c (string-append book "." chapter) text))
                ((_ _ ref n text) (push! v ref (cons (string->number n) text))))
              rows)
    (list b c v)))

;;; ---------------------------------------------------------------------------
;;; Study page: verse HTML
;;; ---------------------------------------------------------------------------

(define (greek-html words)
  "The verse's Greek as plain text; runs of restored TR words are wrapped in
<span class=tr> so they stay marked without the script."
  (let* ((tokens (map (lambda (w)
                        (cons (member "tr" (eighth w))
                              (esc (string-append (second w) (third w) (fourth w)))))
                      words))
         (runs (fold-right (lambda (t acc)
                             (if (and (pair? acc) (eq? (not (car t)) (not (caar acc))))
                                 (cons (cons (car t) (cons (cdr t) (cdar acc))) (cdr acc))
                                 (cons (list (car t) (cdr t)) acc)))
                           '() tokens)))
    (string-join (map (lambda (run)
                        (let ((text (string-join (cdr run) " ")))
                          (if (car run) (string-append "<span class=\"tr\">" text "</span>") text)))
                      runs)
                 " ")))

(define (english-html t anchor notes?)
  (string-append
   "<div class=\"e\"><p class=\"l\">" (esc (assq-ref t 'literal))
   "</p><p class=\"r\">" (esc (assq-ref t 'readable)) "</p>"
   (if notes? (format #f "<a class=\"nl\" href=\"#~a-n\">note</a>" anchor) "")
   "</div>"))

;; #<slug>-<chapter>[-<verse>]; a lettered chapter (Esther's additions,
;; chapter "A") is lowercased: #esther-a-1.
(define (chapter-anchor slug chapter) (string-append slug "-" (string-downcase chapter)))
(define (verse-anchor slug chapter v) (string-append (chapter-anchor slug chapter) "-" (v-verse v)))
(define (chapter-title book chapter)
  (string-append (book-field book 'english)
                 (if (string->number chapter) " " ", addition ") chapter))

(define (verse-html slug v trans verse-notes)
  (let* ((ref (v-ref v))
         (anchor (verse-anchor slug (v-chapter v) v))
         (t (hash-ref trans ref))
         (tr-verse? (every (lambda (w) (member "tr" (eighth w))) (v-words v))))
    (string-append
     "<div class=\"v" (if t (if (string=? (assq-ref t 'status) "reviewed") " t" " t d") "") "\" id=\"" anchor "\">"
     "<a href=\"#" anchor "\">" (v-verse v) "</a>"
     "<p lang=\"grc\"" (if tr-verse? " class=\"trv\"" "") ">" (greek-html (v-words v)) "</p>"
     (if t (english-html t anchor (pair? (hash-ref verse-notes ref '()))) "")
     "</div>\n")))

(define (chapters-of verses)
  "VERSES (printed order) cut into sections, a new one wherever the chapter
label changes: a list of (chapter . verses) in printed order. So the Greek
order shows: Esther 3:1-13, addition B, 3:14-15; Jeremiah's chapters in the
Septuagint's sequence; a verse Swete prints inside another chapter."
  (fold-right (lambda (v acc)
                (if (and (pair? acc) (equal? (caar acc) (v-chapter v)))
                    (cons (cons* (caar acc) v (cdar acc)) (cdr acc))
                    (cons (list (v-chapter v) v) acc)))
              '() verses))

(define (continuations groups)
  "For each (chapter . verses) of GROUPS, how many earlier sections had the
same chapter (0 for a chapter's first section)."
  (let seen ((cs (map car groups)) (before '()))
    (if (null? cs) '()
        (cons (count (lambda (c) (equal? c (car cs))) before) (seen (cdr cs) (cons (car cs) before))))))

(define (section-id slug chapter earlier)
  "The id of a section: the chapter's anchor for its first section, then
<anchor>-part-2, -part-3 ... (never a verse anchor: verse labels are numbers)."
  (if (zero? earlier) (chapter-anchor slug chapter) (format #f "~a-part-~a" (chapter-anchor slug chapter) (+ earlier 1))))

(define (swete-chapter v)
  "Swete's own chapter where V begins, or #f."
  (let ((s (v-swete v))) (and (string-index s #\:) (substring s 0 (string-index s #\:)))))

(define* (chapter-notes-html slug book chapter chapter-verses notes #:optional (earlier 0))
  "EARLIER > 0: a later section of a chapter: its verse notes only, under its own id."
  (match notes
    ((_ chapter-notes verse-notes)
     (let* ((cnotes (if (> earlier 0) '() (hash-ref chapter-notes (string-append (book-field book 'id) "." chapter) '())))
            (vnotes (filter-map (lambda (v) (let ((ns (hash-ref verse-notes (v-ref v) '()))) (and (pair? ns) (cons v ns))))
                                chapter-verses)))
       (if (and (null? cnotes) (null? vnotes))
           ""
           (string-append
            "<details class=\"notes\" id=\"" (section-id slug chapter earlier) "-notes\"><summary>Translation notes</summary>"
            (string-concatenate (map md cnotes))
            (if (null? vnotes)
                ""
                (string-append
                 "<dl>"
                 (string-concatenate
                  (map (match-lambda
                         ((v . ns)
                          (let ((anchor (verse-anchor slug chapter v)))
                            (string-append
                             "<dt id=\"" anchor "-n\"><a href=\"#" anchor "\">" chapter ":" (v-verse v) "</a></dt>"
                             (string-concatenate
                              (map (match-lambda
                                     ((#f . text) (string-append "<dd>" (md text) "</dd>"))
                                     ((n . text)
                                      (let ((w (find (lambda (w) (= (first w) n)) (v-words v))))
                                        (string-append "<dd><span lang=\"grc\">" (esc (third w)) "</span> (word " (number->string n) ") "
                                                       (md text) "</dd>"))))
                                   ns))))))
                       vnotes))
                 "</dl>"))
            "</details>"))))))

;;; ---------------------------------------------------------------------------
;;; Study page: books
;;; ---------------------------------------------------------------------------

(define (book-labels book)
  (let ((verses (book-verses book))
        (role (book-field book 'role))
        (notes (book-field book 'notes)))
    (string-append
     (if (string=? (book-field book 'deuterocanonical) "yes")
         "<p class=\"label\">Deuterocanonical: outside the 39-book Protestant Old Testament; translated last.</p>" "")
     (if (string=? role "comparison") "<p class=\"label\">For comparison only: this is not the main text.</p>" "")
     (if (string-null? notes) "" (string-append "<p class=\"label\">" (esc notes) "</p>"))
     (cond
      ((null? verses) "<p class=\"label missing\">Greek not yet transcribed.</p>")
      ;; A Swete book is partial unless books.tsv records its chapter total
      ;; and every chapter has a table (blank total: always partial).
      ((string=? (book-field book 'testament) "OT")
       (let ((chapters (delete-duplicates (map car (chapters-of verses))))
             (total (string->number (book-field book 'chapters))))
         (if (and total (>= (length chapters) total))
             ""
             (format #f "<p class=\"label missing\">Greek partially transcribed: chapter~a ~a so far.</p>"
                     (if (= 1 (length chapters)) "" "s")
                     (string-join chapters ", ")))))
      (else "")))))

(define (translated? book trans) (any (lambda (v) (hash-ref trans (v-ref v))) (book-verses book)))

(define (book-html book trans notes)
  (let* ((id (book-field book 'id))
         (slug (book-field book 'slug))
         (chapters (chapters-of (book-verses book)))
         (book-notes (hash-ref (first notes) id '())))
    (string-append
     "<section class=\"book\" id=\"" slug "\" data-id=\"" id "\" data-f=\"" (book-stem book) "\""
     (if (translated? book trans) " data-t" "")
     "><h2>" (esc (book-field book 'english)) " <span lang=\"grc\">" (esc (book-field book 'greek)) "</span></h2>"
     (book-labels book)
     (if (null? book-notes) ""
         (string-append "<details class=\"notes\" id=\"" slug "-notes\"><summary>Book translation notes</summary>"
                        (string-concatenate (map md book-notes)) "</details>"))
     (if (null? chapters) ""
         (string-append "<p class=\"chs\">"
                        (string-join (map (lambda (c) (format #f "<a href=\"#~a\">~a</a>" (chapter-anchor slug c) c))
                                          (delete-duplicates (map car chapters))) " ")
                        "</p>"))
     (string-concatenate
      (map (match-lambda*
             (((chapter . chapter-verses) earlier)
              ;; Sections in printed order; a chapter's later sections get
              ;; ids of their own (section-id). data-c is the chapter as in
              ;; refs, for gsb.js.
              (let ((target (section-id slug chapter earlier))
                    (swete (swete-chapter (car chapter-verses))))
                (string-append
                 ;; ~6em per verse is a rough height until the browser has laid
                 ;; the chapter out once (content-visibility then remembers it).
                 "<section class=\"ch\" id=\"" target "\" data-c=\"" chapter
                 "\" style=\"contain-intrinsic-size:auto "
                 (number->string (* 6 (length chapter-verses))) "em\">"
                 "<h3><a href=\"#" target "\">" (esc (chapter-title book chapter)) (if (> earlier 0) " (continued)" "") "</a>"
                 (if (and swete (not (string=? swete chapter)))
                     (string-append " <small title=\"Swete's own chapter number\">Swete " (esc swete) "</small>")
                     "")
                 "</h3>"
                 (chapter-notes-html slug book chapter chapter-verses notes earlier)
                 (string-concatenate (map (lambda (v) (verse-html slug v trans (third notes))) chapter-verses))
                 "</section>"))))
           chapters (continuations chapters)))
     "</section>\n")))

(define (book-url book) (string-append %study (book-field book 'slug) "/"))

(define (book-list-html books)
  "The study index's book list: every book in our order with its progress
(the progress view); a book with Greek links to its page."
  (define (rows testament)
    (string-concatenate
     (filter-map
      (lambda (b)
        (and (string=? (book-field b 'testament) testament)
             (let* ((p (book-progress (book-field b 'id)))
                    (transcribed (assq-ref p 'transcribed)))
               (string-append
                "<tr><td>"
                (if (zero? transcribed)
                    (string-append "<span class=\"missing\">" (esc (book-field b 'english)) "</span>")
                    (format #f "<a href=\"~a\">~a</a>" (book-url b) (esc (book-field b 'english))))
                "</td><td>"
                (cond ((zero? transcribed) "<span class=\"missing\">not yet transcribed</span>")
                      ((= 1 (assq-ref p 'complete)) (num transcribed))
                      (else (format #f "~a <small>(~a~a chapter~a)</small>" (num transcribed) (assq-ref p 'chapters_transcribed)
                                    (if (string-null? (assq-ref p 'chapters)) "" (string-append " of " (assq-ref p 'chapters)))
                                    (if (and (= 1 (assq-ref p 'chapters_transcribed)) (string-null? (assq-ref p 'chapters))) "" "s"))))
                "</td><td>" (if (zero? transcribed) "" (num (assq-ref p 'literal)))
                "</td><td>" (if (zero? transcribed) "" (num (assq-ref p 'readable)))
                "</td></tr>"))))
      books)))
  (define (table caption testament)
    (string-append
     "<div class=\"table-scroll\"><table class=\"progress\"><caption>" caption "</caption>"
     "<thead><tr><th>Book</th><th>Greek (verses)</th><th>Literal</th><th>Readable</th></tr></thead><tbody>"
     (rows testament) "</tbody></table></div>\n"))
  (string-append
   "<nav id=\"books\" aria-label=\"Books\">"
   (table "Old Testament (Septuagint order)" "OT")
   (table "New Testament" "NT")
   "</nav>\n"))

;; Concordance rows: (lemma sense gloss forms-json readable why), file order.
(define (load-glosses)
  (q "SELECT lemma, sense, gloss, forms, ifnull(readable,''), why FROM glosses ORDER BY rowid"))

(define (lemmas-in-order glosses)
  (delete-duplicates (map first glosses)))

(define (concordance-html glosses)
  (let ((by-lemma (group-by first glosses))
        (lemmas (lemmas-in-order glosses)))
    (string-append
     "<section id=\"concordance\"><p>" (num (length lemmas))
     " lemmas. One English gloss per Greek lemma per sense, enforced by a script. Each entry gives the gloss and the reasoning.</p><dl>"
     (string-concatenate
      (map (lambda (lemma)
             (string-append
              "<dt lang=\"grc\" id=\"lemma-" (esc lemma) "\">" (esc lemma) "</dt>"
              (string-concatenate
               (map (match-lambda
                      ((_ sense gloss _ readable why)
                       (string-append "<dd><b>" (if (string-null? gloss) "(not rendered)" (esc gloss))
                                      "</b> <small>(" sense ")</small> "
                                      (if (string-null? readable) "" (string-append "Readable layer: <b>" (esc readable) "</b>. "))
                                      (esc why) "</dd>")))
                    (hash-ref by-lemma lemma)))))
           lemmas))
     "</dl></section>\n")))

(define %intro "
<section id=\"why\">
<h2>Why do this?</h2>
<p>The apostles wrote in Greek, and when they quoted the Old Testament they most often quoted it in Greek, from the Septuagint. Most English Bibles translate the Old Testament from Hebrew and the New from Greek, so a quotation and its source often read differently in English even where the apostle's Greek is word for word the same.</p>
<p>The Greek Source Bible translates the whole Bible from Greek: the Old Testament from the Septuagint and the New Testament from the Greek New Testament, under one consistent vocabulary. Where the New Testament's Greek matches the Septuagint, our English matches. Where an apostle's wording differs, our English shows that too.</p>
<p>Modern English translations of the Septuagint are copyrighted. The public-domain ones are generations old and cover less. No public-domain Greek Septuagint text exists with its words tagged for study. We hold that <a href=\"https://copy.church/\">Scripture and the tools around it should not be gated</a>, so everything here is dedicated to the public domain: the translation, our transcription of the Greek, and all the data behind it. No permission or attribution is needed.</p>
<p>Every translation decision is shown. Each English word can be traced to its Greek word, and the reasons for our choices are recorded beside the text.</p>
<div class=\"table-scroll\"><table>
<thead><tr><th></th><th>Brenton (1844)</th><th>NETS (2007)</th><th>Greek Source Bible</th></tr></thead>
<tbody>
<tr><th>Scope</th><td>Old Testament only</td><td>Old Testament only</td><td>Old and New Testaments in one translation</td></tr>
<tr><th>Greek base</th><td>Vaticanus, via an older printed edition</td><td>Göttingen critical editions, Rahlfs elsewhere</td><td>Swete (Vaticanus-based), our own transcription</td></tr>
<tr><th>English</th><td>KJV-style</td><td>Revises the NRSV</td><td>Fresh: a hyper-literal layer plus a readable layer</td></tr>
<tr><th>Names</th><td>Traditional</td><td>Transliterated Greek</td><td>Traditional</td></tr>
<tr><th>Daniel</th><td>Theodotion only</td><td>Old Greek and Theodotion in parallel</td><td>Old Greek as the text, Theodotion for comparison</td></tr>
<tr><th>License</th><td>Public domain</td><td>Copyrighted</td><td>CC0, including all data</td></tr>
<tr><th>Apparatus</th><td>Sparse footnotes</td><td>Introductions per book</td><td>Word-level alignment, lemma and Strong's number, logged decisions</td></tr>
</tbody></table></div>
<h3 id=\"limits\">Limits, stated up front</h3>
<ul>
<li>Swete's text essentially follows one manuscript, Codex Vaticanus (Alexandrinus where Vaticanus is lacking, as at the start of Genesis), and is less critical than the copyrighted Göttingen editions.</li>
<li>The New Testament base is Nestle 1904, with the longer readings of the Textus Receptus restored and marked.</li>
<li>The translation is drafted with AI assistance and reviewed by the owner. Verses not yet reviewed are marked <i>draft</i>.</li>
<li>Translation is under way: untranslated verses show the Greek alone, and Old Testament books appear as their Greek is transcribed.</li>
</ul>
</section>
<section id=\"sources\">
<h2>Sources</h2>
<ul>
<li><b>Old Testament:</b> H. B. Swete, <i>The Old Testament in Greek according to the Septuagint</i> (Cambridge, 1887-1894; editions of 1907-1912), transcribed by us from public-domain page scans. Our transcription is dedicated to the public domain (CC0).</li>
<li><b>New Testament:</b> Eberhard Nestle's 1904 Greek New Testament (public domain), with the biblicalhumanities.org morphology (CC0).</li>
<li><b>Restored readings:</b> Scrivener's 1894 Textus Receptus (public domain); accents for restored words from the Robinson-Pierpont Byzantine text (public domain).</li>
<li><b>Glosses:</b> the Dodson Greek Lexicon (public domain) and Strong's Greek dictionary (public domain; XML edition CC0).</li>
</ul>
<p>All sources are public domain or CC0. The Greek text, the translation and every decision behind them are published as <a href=\"/bible/versions/gsb/data/\">one open database</a>.</p>
<p><b>Dedication.</b> To the extent possible under law, the authors have dedicated all copyright and related rights in the Greek Source Bible (the translation, the transcription, the notes and all of its data) to the public domain worldwide under <a href=\"https://creativecommons.org/publicdomain/zero/1.0/\">CC0 1.0</a>. No permission or attribution is needed.</p>
</section>
")

(define* (options-html books #:optional current)
  "The sticky bar: book and chapter pickers and the display switches. Hidden
until gsb.js runs; without JS the book list and links do the navigating.
Choosing a book opens its page; CURRENT is the book of this page, if any."
  (define (options testament)
    (string-concatenate
     (filter-map (lambda (b)
                   (and (string=? (book-field b 'testament) testament)
                        (format #f "<option value=\"~a\"~a>~a</option>" (book-field b 'slug)
                                (cond ((null? (book-verses b)) " disabled")
                                      ((and current (string=? (book-field b 'id) (book-field current 'id))) " selected")
                                      (else ""))
                                (esc (book-field b 'english)))))
                 books)))
  (string-append "
<form id=\"options\" hidden>
<label>Book <select name=\"book\"><option value=\"\">Go to…</option>
<optgroup label=\"Old Testament\">" (options "OT") "</optgroup>
<optgroup label=\"New Testament\">" (options "NT") "</optgroup></select></label>
<label>Chapter <select name=\"chapter\" disabled><option value=\"\">–</option></select></label>
<label>English <select name=\"layer\">
<option value=\"both\">Both layers</option>
<option value=\"literal\">Literal</option>
<option value=\"readable\">Readable</option></select></label>
<label>Colors <select name=\"color\">
<option value=\"none\">None</option>
<option value=\"align\">Alignment</option>
<option value=\"clause\">Clauses</option>
<option value=\"pos\">Part of speech</option>
<option value=\"tr\">Restored TR readings</option></select></label>
</form>
"))

(define %legend "
<details id=\"legend\"><summary>How to read this page</summary>
<ul>
<li>Greek on the left, English on the right (stacked on narrow screens). The first English line is the <b>literal</b> layer: Greek word order where English grammar allows, one gloss per Greek word and sense, every supplied word in [brackets]. The second is the <b>readable</b> layer.</li>
<li>Point at, tap or tab to a verse to look up its words: each Greek word then shows its lemma, Strong's number, parsing and gloss.</li>
<li><span class=\"tr\">Dotted underline</span>: a longer Textus Receptus reading restored into the Nestle 1904 base (for example 1 John 5:7). The <i>Restored TR readings</i> color mode highlights them more strongly.</li>
<li><i>Alignment</i> gives each Greek word or word group the same color as its English; pointing at one outlines the other. <i>Clauses</i> colors by clause. <i>Part of speech</i> colors the Greek by its parsing (New Testament only): <span class=\"pv\">verb</span>, <span class=\"pn\">noun</span>, <span class=\"pa\">adjective</span>, <span class=\"pt\">article</span>, <span class=\"pp\">pronoun</span>, <span class=\"pr\">preposition</span>, <span class=\"pc\">conjunction</span>, <span class=\"pd\">adverb</span>, <span class=\"px\">particle</span>.</li>
<li>A dashed rule and the word <i>draft</i> mark English not yet reviewed; a solid rule marks reviewed English. Verses without English are marked <i>not yet translated</i>.</li>
</ul>
</details>
")

(define (asset-version path)
  (number->string (string-hash (call-with-input-file path get-string-all) 4294967296) 16))

(define %links
  "<p class=\"gsb-links\"><a href=\"/bible/versions/gsb/\">Greek Source Bible</a> · <a href=\"/bible/versions/gsb/text/\">Read the text</a> · <a href=\"/bible/versions/gsb/study/\">Study edition</a> · <a href=\"/bible/versions/gsb/study/search/\">Search</a> · <a href=\"/bible/versions/gsb/data/\">Download the data</a></p>\n")

(define* (page-head title #:key (back "/bible/versions/gsb/") (back-name "gsb") (extra ""))
  (string-append
   "<!DOCTYPE html>\n<html lang=\"en\"><head><meta charset=\"UTF-8\">"
   "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
   "<link rel=\"icon\" type=\"image/x-icon\" href=\"/shared/favicons/favicon.ico\">"
   "<link rel=\"stylesheet\" href=\"/shared/styles/openword-theme.css\">"
   extra
   "<title>" (esc title) "</title></head><body>\n"
   "<header><div id=\"header\"><span id=\"header-back\"><a id=\"header-back-link\" href=\"" back "\">&#8612; <code>"
   back-name "</code></a></span></div></header>\n"))

(define (heading tag id text)
  (format #f "<~a><a id=\"~a\" href=\"#~a\" class=\"list-item-internal-link\">~a</a></~a>" tag id id (esc text) tag))

(define (study-assets)
  ;; ?v= changes whenever the file does, so browsers never show a stale copy.
  (string-append
   "<link rel=\"stylesheet\" href=\"/assets/bible/gsb/gsb.css?v=" (asset-version "assets/bible/gsb/gsb.css") "\">"
   "<script src=\"/assets/bible/gsb/gsb.js?v=" (asset-version "assets/bible/gsb/gsb.js") "\" defer></script>"))

(define (forward-script books)
  "A script that sends a link to an anchor this page lacks (#genesis-1-1,
#lemma-ἀρχή) on to the study page that has it: the book whose slug is the
longest prefix of the anchor, or the concordance. Keeps links from the time
the study edition was one page, and from the reading text, working."
  (string-append
   "<script>(function(){var B=" (json (list->vector (map (lambda (b) (book-field b 'slug)) (filter (lambda (b) (pair? (book-verses b))) books))))
   ";function go(){var h=decodeURIComponent(location.hash.slice(1)),s='';if(!h||document.getElementById(h))return;"
   "B.forEach(function(b){if((h===b||h.indexOf(b+'-')===0)&&b.length>s.length)s=b});"
   "if(s)location.replace('" %study "'+s+'/'+location.hash);"
   "else if(h.indexOf('lemma-')===0)location.replace('" %study "concordance/'+location.hash)}"
   "go();addEventListener('hashchange',go)})()</script>\n"))

;;; ---------------------------------------------------------------------------
;;; Listening page: the audio's sound rules with real words, to check by ear
;;; ---------------------------------------------------------------------------

;; Each rule of scripts/lib/gsb-koine.scm, as a pattern on a spelling with its
;; accents, breathings and iota subscripts removed (the diaeresis kept, as
;; "+"), or a test on the full spelling. Kept in step with gsb-koine.scm and
;; gsb/audio/README.md by hand.
(define %listen-rules
  `(("η is a close e" "Not yet i (it had not merged with ι)." "η([^υ]|$)")
    ("ε and αι are an open ɛ" "" "αι|ε[^ιυ]")
    ("ει and ι are i" "" "ει")
    ("ο and ω are both o" "Vowel length was lost." "ω")
    ("ου is u" "" "ου")
    ("υ and οι are ü (IPA y)" "" "οι|(^|[^αεηου])υ")
    ("αυ, ευ before a voiceless consonant: af, ɛf" "" "[αεη]υ[θκξπστφχψ]")
    ("αυ, ευ before a vowel or voiced consonant: av, ɛv" "" "[αεη]υ[αεηιοωβγδζλμνρ]")
    ("β is v" "" "β")
    ("γ before a front vowel is ʝ (a y-like sound)" "" "γ(ε|η|ι|υ|αι|οι)")
    ("γ elsewhere is ɣ (a soft, voiced g)" "" "γ[αοωρλ]")
    ("γγ, γκ, γχ, γξ: ŋg, ŋk, ŋx, ŋks" "" "γ[γκχξ]")
    ("δ is ð (as in English this)" "" "δ")
    ("θ is θ (as in English thin)" "" "θ")
    ("φ is f, χ is x (as in German Bach)" "" "φ|χ")
    ("ζ is z" "" "ζ")
    ("σ before a voiced consonant is z" "κόσμος is ˈkozmos." "σ[βγδμνλρ]")
    ("Rough breathing is silent" "The h had been lost." rough)
    ("Iota subscript is silent" "" iota)
    ("Doubled consonants are said once" "" "λλ|μμ|νν|σσ|ρρ|ττ|ππ|κκ")
    ("A diaeresis splits a vowel pair" "" "\\+")
    ("No written accent: stress on the last syllable" "Mostly Hebrew names and enclitics." unaccented)))

(define (plain-spelling s)
  "S without accents, breathings or iota subscripts; a diaeresis as +."
  (string-concatenate
   (map (lambda (c) (case c ((#\x0308) "+") ((#\x0301 #\x0300 #\x0342 #\x0313 #\x0314 #\x0345) "") (else (string c))))
        (string->list (string-normalize-nfd s)))))

(define (listen-rule-matches? test spelling ipa)
  (let ((d (string-normalize-nfd spelling)))
    (case test
      ((rough) (and (> (string-length d) 1) (char=? (string-ref d 1) #\x0314)))
      ((iota) (string-index d #\x0345))
      ;; several syllables: the IPA marks a stress only then
      ((unaccented) (and (not (string-index d (lambda (c) (memv c '(#\x0301 #\x0342)))))
                         (string-index ipa #\ˈ)))
      (else (string-match test (plain-spelling spelling))))))

(define* (listen-words #:optional (column "word"))
  "Septuagint spellings with audio, most used first: (spelling printed ipa audio count),
PRINTED being the spelling's most common printed form. COLUMN \"lemma\" counts
lemmas (each word with that lemma) instead of printed words."
  (let ((rows (q (string-append "SELECT k.spelling, w." column ", p.ipa, p.audio, count(*)
                  FROM words w
                  JOIN books b ON b.id = w.book AND b.testament = 'OT'
                  JOIN pronunciation_keys k ON k.text = w." column "
                  JOIN pronunciations p ON p.spelling = k.spelling
                  GROUP BY k.spelling, w." column))))
    (let ((by (make-hash-table)))
      (for-each
       (match-lambda
         ((spelling word ipa audio n)
          (let* ((n (string->number n))
                 (old (hash-ref by spelling)))
            (hash-set! by spelling
                       (match old
                         (#f (list spelling word ipa audio n n))
                         ((s w i a total best)
                          (if (> n best) (list s word i a (+ total n) n) (list s w i a (+ total n) best))))))))
       rows)
      (sort (filter (lambda (r) (file-exists? (string-append %audio (fourth r))))
                    (map (match-lambda ((s w i a total _) (list s w i a total))) (hash-map->list (lambda (_ v) v) by)))
            (lambda (a b) (or (> (fifth a) (fifth b)) (and (= (fifth a) (fifth b)) (string<? (car a) (car b)))))))))

(define (listen-row r)
  (match r
    ((_ word ipa audio n)
     (string-append "<li><button type=\"button\" data-audio=\"" (esc audio) "\" lang=\"grc\">▶ " (esc word) "</button> "
                    "<span class=\"ipa\">/" (esc ipa) "/</span> <span class=\"muted\">(" (num n) "×)</span></li>\n"))))

(define (listen-page-html)
  (let ((words (listen-words))
        (lemmas (listen-words "lemma")))
    (string-append
     (page-head "Greek Source Bible: listen" #:back %study #:back-name "study" #:extra (study-assets))
     "<h1>Greek Source Bible: listen</h1>\n"
     %links
     "<p>Every Septuagint word and lemma in the study edition has a recording of how it sounded in Imperial Koine, the Greek of about the first century AD. The recordings are made by a speech synthesizer from rules, listed below with the most used words that follow each rule, so each rule can be checked by ear. The rules and their sources are in <a href=\"https://github.com/jamesaorson/ursinia/blob/main/gsb/audio/README.md\">gsb/audio/README.md</a>. The number after a word is how often it occurs in the Septuagint text so far.</p>\n"
     (string-concatenate
      (map (match-lambda
             ((title note test)
              (let* ((matching (lambda (xs) (take-while* 6 (filter (lambda (r) (listen-rule-matches? test (car r) (third r))) xs))))
                     (printed (matching words))
                     ;; a rule no printed word shows yet (the diaeresis): its lemmas
                     (examples (if (null? printed) (matching lemmas) printed)))
                (string-append "<h2>" (esc title) "</h2>\n"
                               (if (string-null? note) "" (string-append "<p>" (esc note) "</p>\n"))
                               (if (and (null? printed) (pair? examples))
                                   "<p>No printed word in the text yet; these are lemmas, counted by the words that have them.</p>\n" "")
                               (if (null? examples) "<p>No example in the text yet.</p>\n"
                                   (string-append "<ul class=\"listen\">\n" (string-concatenate (map listen-row examples)) "</ul>\n"))))))
           %listen-rules))
     "<h2>The most common words</h2>\n<ul class=\"listen\">\n"
     (string-concatenate (map listen-row (take-while* 40 words)))
     "</ul>\n</body></html>\n")))

(define (take-while* n xs) (if (> (length xs) n) (take xs n) xs))

(define (study-index-html books)
  (string-append
   (page-head "Greek Source Bible: study edition" #:extra (study-assets))
   (options-html books)
   "<h1>Greek Source Bible: study edition</h1>\n"
   %links
   "<p>The whole Bible translated from Greek: the Old Testament from the Septuagint, the New Testament from the Greek New Testament. Greek and English side by side, one page per book; every verse can be linked (<code>/bible/versions/gsb/study/john/#john-3-16</code>), with the same anchors as the other versions on this site. For the English alone, see <a href=\"/bible/versions/gsb/text/\">the reading text</a>; for every English gloss and the reason for it, <a href=\"" %study "concordance/\">the concordance</a>; to hear how the Greek sounded and check the pronunciation rules, <a href=\"" %study "listen/\">listen</a>.</p>\n"
   (book-list-html books)
   %intro
   %legend
   (forward-script books)
   "</body></html>\n"))

(define (pager-html books book)
  "Links to the previous and next books with Greek, and to the book list."
  (let* ((with (filter (lambda (b) (pair? (book-verses b))) books))
         (tail (find-tail (lambda (b) (string=? (book-field b 'id) (book-field book 'id))) with))
         (before (list-head with (- (length with) (length tail))))
         (link (lambda (b text) (format #f "<a href=\"~a\">~a</a>" (book-url b) text))))
    (string-append
     "<p class=\"pager\">"
     (if (pair? before) (link (last before) (string-append "&larr; " (esc (book-field (last before) 'english)))) "")
     (if (pair? before) " · " "")
     "<a href=\"" %study "\">All books</a>"
     (if (pair? (cdr tail)) (string-append " · " (link (cadr tail) (string-append (esc (book-field (cadr tail) 'english)) " &rarr;"))) "")
     "</p>\n")))

(define (book-page-html books book trans notes key)
  "BOOK's study page. KEY (what the page was made from) is kept in a comment
on its second line, for skipping unchanged books."
  (let ((page (string-append
               (page-head (string-append (book-field book 'english) " - Greek Source Bible study edition") #:back %study #:back-name "study"
                          #:extra (study-assets))
               (options-html books book)
               "<h1>Greek Source Bible: study edition</h1>\n"
               %links
               (pager-html books book)
               %legend
               "<main id=\"text\">\n"
               (book-html book trans notes)
               "</main>\n"
               (pager-html books book)
               "</body></html>\n")))
    ;; after "<!DOCTYPE html>\n"
    (string-append (substring page 0 16) "<!-- gsb-source " key " -->\n" (substring page 16))))

(define (concordance-page-html glosses)
  (string-append
   (page-head "Greek Source Bible: concordance" #:back %study #:back-name "study"
              #:extra (string-append "<link rel=\"stylesheet\" href=\"/assets/bible/gsb/gsb.css?v=" (asset-version "assets/bible/gsb/gsb.css") "\">"))
   "<h1>Greek Source Bible: concordance</h1>\n"
   %links
   (concordance-html glosses)
   "</body></html>\n"))

;;; ---------------------------------------------------------------------------
;;; Reading page: the English alone, laid out like the KJV and BSB text pages
;;; ---------------------------------------------------------------------------

(define (chapter-ranges chapters)
  "(\"1\" \"2\" \"3\" \"5\") -> \"1-3, 5\"; a lettered chapter (\"A\") stands alone."
  (let loop ((ns (map (lambda (c) (or (string->number c) c)) (delete-duplicates chapters))) (acc '()))
    (match ns
      (() (string-join (reverse acc) ", "))
      ((a . rest)
       (let run ((b a) (rest rest))
         (if (and (number? b) (pair? rest) (eqv? (car rest) (+ b 1)))
             (run (car rest) (cdr rest))
             (loop rest (cons (if (eqv? a b) (format #f "~a" a) (format #f "~a-~a" a b)) acc))))))))

;;; ---------------------------------------------------------------------------
;;; Progress: the progress and progress_totals views (gsb/schema.sql)
;;; ---------------------------------------------------------------------------

(define %progress-columns '(book english testament transcribed chapters_transcribed chapters complete literal readable accepted))

(define progress-rows
  (let ((rows #f))
    (lambda ()
      "The progress view, in book order: alists keyed by %progress-columns."
      (unless rows
        (set! rows (map (lambda (r) (map (lambda (k v) (cons k (if (memq k '(book english testament chapters)) v (string->number v))))
                                         %progress-columns r))
                        (q "SELECT book, english, testament, transcribed, chapters_transcribed, ifnull(chapters,''),
                                   transcription_complete, literal, readable, accepted FROM progress ORDER BY ord"))))
      rows)))

(define (book-progress id) (find (lambda (r) (string=? (assq-ref r 'book) id)) (progress-rows)))

(define (progress-table)
  "The progress table: one row per Old Testament book with Greek, the Old
Testament total, the New Testament as one row, and the overall total."
  (let* ((rows (progress-rows))
         (ot (filter (lambda (r) (and (string=? (assq-ref r 'testament) "OT") (> (assq-ref r 'transcribed) 0))) rows))
         (totals (map (match-lambda ((scope books started . counts) (cons* scope (string->number books) (string->number started) (map string->number counts))))
                      (q "SELECT scope, books, books_started, transcribed, literal, readable, accepted FROM progress_totals")))
         (pct (lambda (n of) (if (zero? of) "" (format #f " <small>(~a%)</small>" (let ((p (* 100.0 (/ n of)))) (if (and (> p 0) (< p 1)) "<1" (inexact->exact (round p))))))))
         (cells (lambda (transcribed literal readable accepted greek-note)
                  (string-append "<td>" (num transcribed) greek-note "</td>"
                                 (string-concatenate (map (lambda (n) (string-append "<td>" (num n) (pct n transcribed) "</td>"))
                                                          (list literal readable accepted))))))
         (total-row (lambda (label t)
                      (match t ((_ _ _ transcribed literal readable accepted)
                                (string-append "<tr><th>" label "</th>" (cells transcribed literal readable accepted "") "</tr>")))))
         (ot-total (assoc "OT" totals))
         (nt-total (assoc "NT" totals)))
    (string-append
     "<div class=\"table-scroll\"><table class=\"progress\"><thead><tr><th>Book</th><th>Greek transcribed</th><th>Literal</th><th>Readable</th><th>Accepted</th></tr></thead><tbody>"
     (string-concatenate
      (map (lambda (r)
             (string-append "<tr><td>" (esc (assq-ref r 'english)) "</td>"
                            (cells (assq-ref r 'transcribed) (assq-ref r 'literal) (assq-ref r 'readable) (assq-ref r 'accepted)
                                   (if (= 1 (assq-ref r 'complete))
                                       " <small>(complete)</small>"
                                       (format #f " <small>(~a~a chapter~a)</small>" (assq-ref r 'chapters_transcribed)
                                               (if (string-null? (assq-ref r 'chapters)) "" (string-append " of " (assq-ref r 'chapters)))
                                               (if (and (= 1 (assq-ref r 'chapters_transcribed)) (string-null? (assq-ref r 'chapters))) "" "s"))))
                            "</tr>"))
           ot))
     (total-row "Old Testament" ot-total)
     (total-row (format #f "New Testament <small>(~a books, not being worked on now)</small>" (second nt-total)) nt-total)
     (total-row "All" (assoc "all" totals))
     "</tbody></table></div>"
     (format #f "<p>Verses. Literal, readable and accepted are percentages of the verses transcribed; accepted means the owner has accepted the readable verse. ~a of the ~a Old Testament books are not yet started.</p>\n"
             (- (second ot-total) (third ot-total)) (second ot-total)))))

(define (readable texts v)
  "V's readable English (TEXTS: load-readable), or #f when it has none."
  (hash-ref texts (v-ref v)))

(define (readable? book trans) (any (lambda (v) (readable trans v)) (book-verses book)))

(define (reading-book-html book trans)
  (let* ((slug (book-field book 'slug))
         (verses (book-verses book))
         (done (filter (lambda (v) (readable trans v)) verses))
         (chapters (filter-map (match-lambda ((c . vs) (let ((ds (filter (lambda (v) (readable trans v)) vs)))
                                                          (and (pair? ds) (cons c ds)))))
                               (chapters-of verses))))
    (string-append
     (heading "h2" slug (book-field book 'english)) "\n"
     "<p><i>"
     (let* ((p (book-progress (book-field book 'id)))
            (transcribed (assq-ref p 'transcribed)) (literal (assq-ref p 'literal)) (readable (assq-ref p 'readable)))
       (cond ((zero? transcribed) "Not yet translated; the Greek is not yet transcribed.")
             ((and (zero? readable) (> literal 0))
              (format #f "Readable translation not yet written (literal draft of ~a of ~a verses and the Greek in the <a href=\"~a\">study edition</a>)."
                      (num literal) (num transcribed) (book-url book)))
             ((zero? readable) (format #f "Not yet translated (~a verses of Greek transcribed)." (num transcribed)))
             ((= readable transcribed) "Readable translation (draft).")
             (else (format #f "Readable translation so far: chapter~a ~a (~a of the ~a verses transcribed). Draft."
                           (if (= 1 (length chapters)) "" "s") (chapter-ranges (map car chapters))
                           (num readable) (num transcribed)))))
     "</i></p>\n"
     (string-concatenate
      (map (match-lambda*
             (((chapter . vs) earlier)
              (string-append
               (if (> earlier 0)
                   (string-append "<h3>" (esc (chapter-title book chapter)) " (continued)</h3>")
                   (heading "h3" (chapter-anchor slug chapter) (chapter-title book chapter)))
               "\n"
               (string-concatenate
                (map (lambda (v)
                       (let ((anchor (verse-anchor slug chapter v)))
                         (format #f "<p id=\"~a\"><strong><a href=\"#~a\">~a</a></strong> ~a</p>\n"
                                 anchor anchor (v-verse v) (esc (readable trans v)))))
                     vs)))))
           chapters (continuations chapters))))))

(define (reading-html books trans)
  (string-append
   (page-head "Greek Source Bible")
   (heading "h1" "greek-source-bible" "Greek Source Bible") "\n"
   %links
   "<p>This is the readable translation. It is made after the literal, word-for-word translation, and so far covers only the chapters listed below. For the literal translation and the Greek beside it, word by word, see the <a href=\"/bible/versions/gsb/study/\">study edition</a>.</p>\n"
   "<p>The translation is drafted with AI assistance and reviewed by the owner (<a href=\"/bible/versions/gsb/#limits\">limits</a>). The Old Testament comes first; books are listed as they are translated.</p>\n"
   (string-concatenate
    (map (lambda (b) (reading-book-html b trans))
         (filter (lambda (b) (or (and (string=? (book-field b 'testament) "OT") (string=? (book-field b 'role) "main"))
                                 (readable? b trans)))
                 books)))
   ;; This address used to be the study edition: a link to a verse not
   ;; translated yet goes on to its Greek on the book's study page.
   (forward-script books)
   "</body></html>\n"))

;;; ---------------------------------------------------------------------------
;;; Landing page
;;; ---------------------------------------------------------------------------

(define (sibling-nav)
  "Previous/next links among the Bible versions, as the markdown pages have."
  (let* ((dir "templates/bible/versions")
         (names (sort (filter (lambda (n) (and (not (member n '("." "..")))
                                               (file-exists? (string-append dir "/" n "/index.md"))))
                              (or (scandir dir) '()))
                      string<?))
         (tail (member "gsb" names))
         (prev (and tail (let ((before (list-head names (- (length names) (length tail))))) (and (pair? before) (last before)))))
         (next (and tail (pair? (cdr tail)) (cadr tail)))
         (title (lambda (n) (esc (or (read-frontmatter-title (string-append dir "/" n "/index.md")) n)))))
    (if (not (or prev next))
        ""
        (string-append
         "<nav id=\"page-nav\">"
         (if prev (format #f "<a id=\"nav-prev\" href=\"/bible/versions/~a/\">&larr; ~a</a>" prev (title prev)) "")
         (if (and prev next) " " "")
         (if next (format #f "<a id=\"nav-next\" href=\"/bible/versions/~a/\" style=\"float: right;\">~a &rarr;</a>" next (title next)) "")
         "</nav><script>document.addEventListener('keydown',function(e){if(e.altKey||e.ctrlKey||e.metaKey)return;if(e.key==='ArrowLeft'){var a=document.getElementById('nav-prev');if(a)a.click();}if(e.key==='ArrowRight'){var a=document.getElementById('nav-next');if(a)a.click();}});</script>"))))

(define (download-html)
  (string-append
   "<section id=\"download\" style=\"border:1px solid currentColor;border-radius:6px;padding:0.2em 1em;margin:1em 0\">"
   (heading "h2" "download-the-data" "Download the data")
   (if (file-exists? %plain)
       (string-append
        "<p><a href=\"/bible/versions/gsb/data/gsb.sqlite\" download><b>gsb.sqlite</b></a> (" (megabytes %db)
        "; <a href=\"/bible/versions/gsb/data/gsb.sqlite.gz\" download>compressed</a>, " (megabytes %gz)
        "). CC0: no permission or attribution needed.</p>")
       ;; Over the hosting limit (see the Makefile): the compressed file only.
       (string-append
        "<p><a href=\"/bible/versions/gsb/data/gsb.sqlite.gz\" download><b>gsb.sqlite.gz</b></a> (" (megabytes %gz)
        ", unpacks to " (megabytes %db) "). CC0: no permission or attribution needed.</p>"
        "<p>The database is too large to publish uncompressed. Unpack it with <code>gunzip gsb.sqlite.gz</code> (macOS and Linux; on macOS double-clicking it also works), or 7-Zip on Windows.</p>"))
   "<p>One SQLite file with the whole project: the Greek text with every word tagged, the translation and its word-by-word alignment, the concordance with the reason for each English gloss, the notes, and every decision made in transcribing the Septuagint. Every page of this translation is made from it. <a href=\"/bible/versions/gsb/data/\">What is in it, what it is for, and how to use it.</a></p>"
   "</section>\n"))

(define (landing-html)
  (string-append
   (page-head "Ursinia - GSB" #:back "/bible/versions/" #:back-name "versions")
   (heading "h1" "ursinia---gsb" "Ursinia - GSB") "\n"
   "<p>The Greek Source Bible (or, less formally, the New James Version): the whole Bible translated from Greek, the Old Testament from the Septuagint and the New Testament from the Greek New Testament. A work in progress, dedicated to the public domain (CC0).</p>\n"
   "<ul>"
   "<li><a href=\"/bible/versions/gsb/text/\">Full text</a>: the readable translation, so far as it is written</li>"
   "<li><a href=\"/bible/versions/gsb/study/\">Study edition</a>: Greek and English side by side, word by word, with every translation decision</li>"
   "<li><a href=\"/bible/versions/gsb/data/\">Data</a>: the whole project as one SQLite database</li>"
   "</ul>\n"
   (download-html)
   (heading "h2" "progress" "Progress") "\n"
   (progress-table)
   (heading "h2" "self-hosted-(downloads-a-file)" "Self-Hosted (downloads a file)")
   "<ul>"
   (if (file-exists? %plain) "<li><a href=\"/bible/versions/gsb/data/gsb.sqlite\">GSB - Database (SQLite)</a></li>" "")
   "<li><a href=\"/bible/versions/gsb/data/gsb.sqlite.gz\">GSB - Database (SQLite, gzip)</a></li>"
   "<li><a href=\"/bible/versions/gsb/data/schema.sql\">GSB - Schema and data dictionary</a></li></ul>\n"
   %intro
   (sibling-nav)
   "</body></html>\n"))

;;; ---------------------------------------------------------------------------
;;; Data page
;;; ---------------------------------------------------------------------------

(define (meta key) (match (q (format #f "SELECT value FROM meta WHERE key = '~a'" key)) (((v)) v) (_ "")))

(define (schema-docs schema)
  "Alist name -> description, from the comments in SCHEMA above (or beside)
each CREATE TABLE / VIEW."
  (let loop ((lines (string-split schema #\newline)) (comment '()) (acc '()))
    (match lines
      (() (reverse acc))
      ((l . rest)
       (cond
        ((string-prefix? "-- " l) (loop rest (append comment (list (substring l 3))) acc))
        ((string-match "^CREATE (VIRTUAL )?(TABLE|VIEW) ([a-z_]+)[^-]*(-- (.*))?" l)
         => (lambda (m)
              (loop rest '()
                    (acons (match:substring m 3)
                           (if (match:substring m 5) (match:substring m 5)
                               ;; first sentence of the comment block
                               (let ((s (string-join comment " ")))
                                 (match (string-contains s ". ") (#f s) (i (substring s 0 (+ i 1)))))) acc))))
        (else (loop rest '() acc)))))))

(define (code-block kind text)
  "A code block; assets/bible/gsb/copy.js gives it a copy button (KIND is
\"query\" or \"command\", for the button's name)."
  (string-append "<pre data-copy=\"" kind "\"><code>" (esc text) "</code></pre>"))

(define %queries
  `(("Search the Septuagint by lemma"
     "Every Old Testament verse with a form of λόγος, the word and how it is translated so far."
     "SELECT e.ref, e.word, e.english
FROM word_english e
JOIN verses v USING (ref)
JOIN books b ON b.id = v.book
WHERE b.testament = 'OT' AND e.lemma = 'λόγος'
ORDER BY v.id;")
    ("Search the text"
     "Full text over the Greek, the Greek without accents (write final sigma as σ), the lemmas and the English."
     "SELECT v.ref, v.greek
FROM search JOIN verses v ON v.id = search.rowid
WHERE search MATCH 'greek_plain: αρχη'
ORDER BY v.id;")
    ("Find every place a Greek word is rendered a given way"
     "Which Greek words are translated \"firmament\", and how each English rendering of ἀρχή is used."
     "SELECT ref, word, lemma, sense, english
FROM word_english WHERE english LIKE '%firmament%';

SELECT sense, english, count(*) AS uses
FROM word_english WHERE lemma = 'ἀρχή' AND english IS NOT NULL
GROUP BY sense, english;")
    ("Compare a New Testament quotation with its Septuagint source"
     "Old Testament verses sharing the most lemmas with Matthew 19:5 (which quotes Genesis 2:24), leaving out the commonest words."
     "WITH q AS (
  SELECT DISTINCT lemma FROM words
  WHERE ref = 'matt.19.5'
    AND lemma NOT IN ('ὁ', 'καί', 'αὐτός', 'εἰμί', 'δέ', 'εἰς', 'ἐν', 'λέγω'))
SELECT w.ref, count(DISTINCT w.lemma) AS shared, v.greek
FROM words w
JOIN books b ON b.id = w.book
JOIN verses v ON v.ref = w.ref
WHERE b.testament = 'OT' AND w.lemma IN (SELECT lemma FROM q)
GROUP BY w.ref ORDER BY shared DESC LIMIT 5;")
    ("Pull the transcription decisions for a verse"
     "Every place on the printed lines of Genesis 1:1 where the readings disagreed, and the page as we transcribed it."
     "SELECT leaf, line, reading_a, reading_b, reading_c, chosen, basis
FROM verse_decisions WHERE ref = 'gen.1.1';

SELECT p.text FROM transcription_pages p
JOIN verses v ON v.book = p.book AND v.leaf_first = p.leaf
WHERE v.ref = 'gen.1.1';")
    ("Look up a word in the lexicon and the concordance"
     "Strong's entry and our glosses with their reasoning."
     "SELECT l.strong, l.gloss, l.definition, g.sense, g.gloss AS ours, g.why
FROM lexicon l LEFT JOIN glosses g ON g.lemma = l.lemma
WHERE l.lemma = 'ἀρχή';")
    ("Track progress"
     "Verses per Old Testament book: Greek transcribed, literal English, readable English, and readable verses the owner has accepted; then the totals."
     "SELECT english, transcribed, literal, readable, accepted, transcription_complete
FROM progress WHERE testament = 'OT' AND transcribed > 0 ORDER BY ord;

SELECT * FROM progress_totals;")
    ("Build your own reader or app"
     "A chapter with Greek and English side by side, as JSON."
     "sqlite3 -json gsb.sqlite \\
  \"SELECT verse, greek, literal FROM verse_text
   WHERE book = 'gen' AND chapter = 1\" > genesis-1.json")))

(define (data-html books)
  (let* ((docs (schema-docs (meta "schema")))
         (tables (q "SELECT name, type FROM sqlite_master WHERE type IN ('table','view') AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'search_%' ORDER BY rowid"))
         (ot (filter (lambda (b) (string=? (book-field b 'testament) "OT")) books))
         (transcribed (filter (lambda (b) (pair? (book-verses b))) ot))
         (pages (q "SELECT count(*), sum(status = 'done') FROM transcription_pages")))
    (string-append
     (page-head "Greek Source Bible: data"
                #:extra (string-append
                         "<link rel=\"stylesheet\" href=\"/assets/bible/gsb/copy.css?v=" (asset-version "assets/bible/gsb/copy.css") "\">"
                         "<script src=\"/assets/bible/gsb/copy.js?v=" (asset-version "assets/bible/gsb/copy.js") "\" defer></script>"))
     (heading "h1" "greek-source-bible-data" "Greek Source Bible: data") "\n"
     %links
     "<p>The whole Greek Source Bible project is one SQLite database. Every page of this translation is made from it and from nothing else, so what you download is everything we have: the Greek text, every word's lemma, Strong's number and grammar tag, the translation and which Greek words each piece of English translates, our concordance with the reason for every gloss, the notes, and every decision made while transcribing Swete's Septuagint from the page scans.</p>\n"
     (download-html)
     (format #f "<p>Also: <a href=\"schema.sql\">schema.sql</a>, the schema with every column explained. Data as of ~a.</p>\n" (esc (meta "updated")))

     (heading "h2" "what-it-is-for" "What it is for") "\n"
     "<p>There is no other public-domain Septuagint with its words tagged. Use it to study the Greek Old Testament and its use in the New, to check our translation word by word, or to build your own Bible software with no license to negotiate. Each example below can be pasted into <code>sqlite3 gsb.sqlite</code>.</p>\n"
     (string-concatenate
      (map (match-lambda
             ((title text sql)
              (string-append "<h3>" (esc title) "</h3><p>" (esc text) "</p>" (code-block (if (string-prefix? "sqlite3 " sql) "command" "query") sql) "\n")))
           %queries))

     (heading "h2" "how-to-open-it" "How to open it") "\n"
     "<ul><li>The <code>sqlite3</code> command-line program, which comes with macOS and most Linux systems. Open the file, then list the tables and show one table's columns:"
     (code-block "command" "sqlite3 gsb.sqlite") (code-block "command" ".tables\n.schema words") "</li>"
     "<li><a href=\"https://sqlitebrowser.org/\">DB Browser for SQLite</a>, to browse and query it in a window.</li>"
     "<li><a href=\"https://datasette.io/\">Datasette</a> serves it as a website with search and JSON:" (code-block "command" "datasette gsb.sqlite") "</li>"
     "<li>Any programming language's SQLite library.</li></ul>\n"
     "<p>The compressed copy unpacks to the same file with:" (code-block "command" "gunzip gsb.sqlite.gz") "</p>\n"

     (heading "h2" "tables" "What is in it") "\n"
     "<div class=\"table-scroll\"><table><thead><tr><th>Table</th><th>Rows</th><th>What</th></tr></thead><tbody>"
     (string-concatenate
      (map (match-lambda
             ((name type)
              (format #f "<tr><td><code>~a</code>~a</td><td>~a</td><td>~a</td></tr>"
                      name (if (string=? type "view") " (view)" "")
                      (if (string=? type "view") "" (num (string->number (caar (q (format #f "SELECT count(*) FROM \"~a\"" name))))))
                      (esc (or (assoc-ref docs name) "")))))
           tables))
     "</tbody></table></div>\n"
     "<p>Verses are addressed as <code>gen.1.1</code>, words as a verse and a number from 1. Empty values are NULL; flags and lists are JSON arrays.</p>\n"
     "<p>To keep the file small enough to publish, a few large tables store a value only once: <code>verses.printed</code> is set only where Swete's print differs from <code>verses.greek</code> (the <code>verse_text</code> view fills it in), and the transcription decisions are kept compactly in <code>transcription_decision_rows</code> and <code>transcription_bases</code>; query them through the <code>transcription_decisions</code> view, which has every value spelled out.</p>\n"

     (heading "h2" "done-so-far" "What is done and what is not") "\n"
     (progress-table)
     "<ul>"
     (format #f "<li><b>Greek, Old Testament:</b> ~a of ~a books transcribed so far (~a), from ~a scan pages.</li>"
             (length transcribed) (length ot)
             (esc (string-join (map (lambda (b) (book-field b 'english)) transcribed) ", "))
             (num (string->number (caar pages))))
     "<li><b>Greek, New Testament:</b> complete (Nestle 1904 with the longer Textus Receptus readings restored).</li>"
     "<li><b>Translation:</b> all draft. The literal layer for the whole Old Testament comes next; the readable translation, which is what the reading text shows, will be made from it afterwards.</li>"
     "<li><b>Lemmas:</b> Septuagint words have a lemma only where the same form occurs in the New Testament data, or where we have supplied one while translating (see the <code>lxx_coverage</code> table).</li>"
     "</ul>\n"

     (heading "h2" "known-gaps" "Known gaps in open resources") "\n"
     (md (meta "resource_gaps"))

     (heading "h2" "license" "License") "\n"
     "<p>" (esc (meta "license_statement")) "</p>\n"
     "</body></html>\n")))

;;; ---------------------------------------------------------------------------
;;; Data files for the study page's script
;;; ---------------------------------------------------------------------------

(define (tsv header rows)
  (string-append (string-join header "\t") "\n"
                 (string-concatenate (map (lambda (r) (string-append (string-join r "\t") "\n")) rows))))

(define (greek-tsv book)
  (tsv '("ref" "n" "pre" "word" "post" "lemma" "strong" "morph" "flags")
       (append-map (lambda (v)
                     (map (match-lambda
                            ((n pre word post lemma strong morph flags)
                             (list (v-ref v) (number->string n) pre word post lemma strong morph (string-join flags ","))))
                          (v-words v)))
                   (book-verses book))))

(define (translation-json book trans)
  "JSON of a book's translated verses, keyed by chapter.verse:
{\"1.1\": {\"s\": status, \"l\": [[clause, text, [n...], [sense...], [cont n...]]...],
\"r\": [[text, [n...]]...] (aligned readable only)}}. Clause -1 = none. A
word's sense is the one its own segment uses (null when the lemma is not in
the concordance); [cont n...], present only when non-empty, lists the words of
[n...] whose own segment is an earlier one (the English continues it)."
  (json
   (filter-map
    (lambda (v)
      (let ((t (hash-ref trans (v-ref v))))
        (and t
             (let* ((senses (filter-map (match-lambda ((n cont? sense) (and (not cont?) (cons n sense))))
                                        (append-map third (assq-ref t 'segs))))
                    (sense-of (lambda (n) (match (assv-ref senses n) ((or #f "") 'null) (s s)))))
               (cons (string-append (v-chapter v) "." (v-verse v))
                     `(("s" . ,(assq-ref t 'status))
                       ("l" . ,(list->vector
                                (map (match-lambda
                                       ((clause text refs)
                                        (let ((conts (filter-map (match-lambda ((n #t _) n) (_ #f)) refs)))
                                          (list->vector
                                           (append
                                            (list clause text
                                                  (list->vector (map first refs))
                                                  (list->vector (map (lambda (r) (sense-of (first r))) refs)))
                                            (if (null? conts) '() (list (list->vector conts))))))))
                                     (assq-ref t 'segs))))
                       ,@(if (null? (assq-ref t 'rsegs))
                             '()
                             `(("r" . ,(list->vector
                                        (map (match-lambda ((_ text refs) (vector text (list->vector (map first refs)))))
                                             (assq-ref t 'rsegs))))))))))))
    (book-verses book))))

(define (glosses-json glosses)
  (let ((by-lemma (group-by first glosses)))
    (string-append
     "{"
     (string-join
      (map (lambda (lemma)
             (string-append (json lemma) ":["
                            (string-join (map (match-lambda
                                                ((_ sense _ forms _ why) (string-append "[" (json sense) "," forms "," (json why) "]")))
                                              (hash-ref by-lemma lemma))
                                         ",")
                            "]"))
           (lemmas-in-order glosses))
      ",")
     "}")))

;;; ---------------------------------------------------------------------------
;;; Main
;;; ---------------------------------------------------------------------------

;; Skipping unchanged book pages. A page's key is the renderer's (this file
;; and what it reads besides the database, plus the book list every page
;; shows) and the SHA3 hash of the book's rows, computed by sqlite3's
;; sha3_query(). Without that function every page is rendered.

(define (book-hashes)
  "Hash book id -> hex SHA3 of its rows in every table its page and data files use."
  (let ((table (make-hash-table)))
    (catch #t
      (lambda ()
        (for-each
         (match-lambda ((id h) (hash-set! table id h)))
         (q "SELECT id, hex(sha3_query(printf(
               'SELECT * FROM books WHERE id = %Q;
                SELECT id, ref, chapter, verse, swete_ref FROM verses WHERE book = %Q ORDER BY id;
                SELECT * FROM words WHERE ref >= %Q AND ref < %Q;
                SELECT * FROM translation WHERE ref >= %Q AND ref < %Q;
                SELECT * FROM translation_segments WHERE ref >= %Q AND ref < %Q;
                SELECT * FROM translation_words WHERE ref >= %Q AND ref < %Q;
                SELECT * FROM notes WHERE book = %Q ORDER BY id',
               id, id, id || '.', id || '/', id || '.', id || '/', id || '.', id || '/', id || '.', id || '/', id)))
             FROM books")))
      (lambda _ (format (current-error-port) "gsb-site: this sqlite3 has no sha3_query(); rendering every book~%")))
    table))

(define (renderer-key books)
  (number->string
   (string-hash
    (string-append (slurp "scripts/gsb-site.scm") (slurp "scripts/lib/md.scm") (slurp "scripts/lib/gsb-db.scm")
                   (asset-version "assets/bible/gsb/gsb.css") (asset-version "assets/bible/gsb/gsb.js")
                   (string-join (map (lambda (b) (string-join (list (book-field b 'slug) (book-field b 'english) (book-field b 'testament)
                                                                    (if (pair? (book-verses b)) "1" "0")) " "))
                                     books)
                                "\n"))
    4294967296)
   16))

(define (page-key path)
  "The key recorded on the second line of the page at PATH, or #f."
  (and (file-exists? path)
       (call-with-input-file path
         (lambda (port)
           (read-line port)
           (let ((m (string-match "^<!-- gsb-source (.*) -->$" (let ((l (read-line port))) (if (eof-object? l) "" l)))))
             (and m (match:substring m 1)))))))

;;; ---------------------------------------------------------------------------
;;; Search (study/search/): a static index, loaded in shards on demand
;;; ---------------------------------------------------------------------------
;;
;; data/search/
;;   verses.tsv          id book chapter verse (verses.id, the ids the shards use)
;;   books.tsv           id slug english file (the books with Greek)
;;   l-<a>.json          lemmas whose plain form starts with <a>: {"κῆτος": [ids]}
;;   g-<a>.json          Greek words as printed, plain (no accents, lowercase, σ):
;;                       {"κητη": [ids]}
;;   e-<a>.json          English words of either layer, lowercase: {"sea": [ids]}
;;   text/NN-<id>.tsv    id greek english: the verse text shown with a result
;;   key.txt             what the files were made from; unchanged, they are not rebuilt
;;
;; Id lists are sorted and delta-coded ([3,1,5] is 3,4,9). <a> is the first
;; letter in ASCII (Greek letters as in Beta Code), else x. The plain form is
;; the same in assets/bible/gsb/search.js: keep the two in step.

(define (plain-greek s)
  "S without accents, breathings or elision marks, lowercase, ς as σ."
  (string-normalize-nfc
   (list->string
    (filter-map (lambda (c)
                  (cond ((<= #x0300 (char->integer c) #x036F) #f)
                        ((memv c '(#\x2019 #\x02BC #\x1FBD #\')) #f)
                        ((char=? c #\x03C2) #\x03C3)
                        (else (char-downcase c))))
                (string->list (string-normalize-nfd s))))))

(define %shard-letters
  '((#\α . "a") (#\β . "b") (#\γ . "g") (#\δ . "d") (#\ε . "e") (#\ζ . "z") (#\η . "h") (#\θ . "q")
    (#\ι . "i") (#\κ . "k") (#\λ . "l") (#\μ . "m") (#\ν . "n") (#\ξ . "c") (#\ο . "o") (#\π . "p")
    (#\ρ . "r") (#\σ . "s") (#\τ . "t") (#\υ . "u") (#\φ . "f") (#\χ . "x") (#\ψ . "y") (#\ω . "w")))

(define (shard-letter plain)
  "The shard of a plain Greek or lowercase English term."
  (if (string-null? plain) "x"
      (let ((c (string-ref plain 0)))
        (or (assv-ref %shard-letters c)
            (and (char<=? #\a c #\z) (string c))
            "x"))))

(define (english-words text)
  (filter (lambda (w) (not (string-null? w)))
          (string-split (string-map (lambda (c) (if (char-alphabetic? c) (char-downcase c) #\space)) text) #\space)))

(define (sorted-unique ns)
  "NS sorted, each number once."
  (let loop ((ns (sort ns <)) (acc '()))
    (cond ((null? ns) (reverse acc))
          ((and (pair? acc) (= (car ns) (car acc))) (loop (cdr ns) acc))
          (else (loop (cdr ns) (cons (car ns) acc))))))

(define (search-index! data hashes renderer)
  "Write data/search/ unless what it was made from is unchanged."
  (let* ((dir (string-append data "search/"))
         (key-file (string-append dir "key.txt"))
         (key (number->string
               (string-hash (string-append renderer (string-join (sort (hash-map->list (lambda (k v) (string-append k " " v)) hashes) string<?) "\n"))
                            4294967296)
               16)))
    (unless (and (file-exists? key-file) (equal? (slurp key-file) key))
      (let ((shards (make-hash-table))) ; "l-a" -> hash term -> list of ids
        (define (add! kind term plain id)
          (let* ((name (string-append kind "-" (shard-letter plain)))
                 (h (or (hash-ref shards name) (let ((h (make-hash-table))) (hash-set! shards name h) h))))
            (hash-set! h term (cons id (hash-ref h term '())))))
        (for-each (match-lambda ((id lemma) (add! "l" lemma (plain-greek lemma) (string->number id))))
                  (q "SELECT DISTINCT v.id, w.lemma FROM words w JOIN verses v ON v.ref = w.ref WHERE w.lemma <> ''"))
        (for-each (match-lambda ((id word) (let ((p (plain-greek word))) (unless (string-null? p) (add! "g" p p (string->number id))))))
                  (q "SELECT DISTINCT v.id, w.word FROM words w JOIN verses v ON v.ref = w.ref"))
        (for-each (match-lambda ((id text) (for-each (lambda (w) (add! "e" w w (string->number id))) (english-words text))))
                  (q "SELECT v.id, t.text FROM translation t JOIN verses v ON v.ref = t.ref"))
        (for-each
         (lambda (name)
           (let ((h (hash-ref shards name)))
             (emit (string-append dir name ".json")
                   (string-append
                    "{"
                    (string-join
                     (map (lambda (term)
                            (let ((ids (sorted-unique (hash-ref h term))))
                              (string-append (json term) ":["
                                             (string-join (map number->string (map - ids (cons 0 (drop-right ids 1)))) ",")
                                             "]")))
                          (sort (hash-map->list (lambda (k _) k) h) string<?))
                     ",\n")
                    "}\n"))))
         (sort (hash-map->list (lambda (k _) k) shards) string<?))
        (emit (string-append dir "verses.tsv")
              (tsv '("id" "book" "chapter" "verse") (q "SELECT id, book, chapter, verse FROM verses ORDER BY id")))
        (emit (string-append dir "books.tsv")
              (tsv '("id" "slug" "english" "file")
                   (q "SELECT id, slug, english, nn || '-' || id FROM books WHERE id IN (SELECT DISTINCT book FROM verses) ORDER BY ord")))
        (let ((texts (group-by car (q "SELECT v.book, v.id, v.greek, ifnull(t.text, '')
                                       FROM verses v LEFT JOIN translation t ON t.ref = v.ref AND t.layer = 'literal'
                                       ORDER BY v.id"))))
          (for-each (match-lambda
                      ((book file)
                       (emit (string-append dir "text/" file ".tsv")
                             (tsv '("id" "greek" "english") (map cdr (hash-ref texts book '()))))))
                    (q "SELECT id, nn || '-' || id FROM books WHERE id IN (SELECT DISTINCT book FROM verses)")))
        (emit key-file key)))))

(define (search-page-html)
  (string-append
   (page-head "Greek Source Bible: search" #:back %study #:back-name "study"
              #:extra (string-append (study-assets)
                                     "<script src=\"/assets/bible/gsb/search.js?v=" (asset-version "assets/bible/gsb/search.js") "\" defer></script>"))
   "<h1>Greek Source Bible: search</h1>\n"
   %links
   "<form id=\"search\" class=\"search\" role=\"search\">"
   "<label>Find <select name=\"kind\">"
   "<option value=\"greek\">Greek words</option>"
   "<option value=\"lemma\">lemmas (dictionary forms)</option>"
   "<option value=\"english\">English words</option>"
   "</select></label> "
   "<input name=\"q\" type=\"search\" lang=\"grc\" aria-label=\"Search for\" placeholder=\"κῆτος\" autocomplete=\"off\"> "
   "<button type=\"submit\">Search</button>"
   "</form>\n"
   "<p class=\"search-help\">Greek is matched without accents or breathings, and capitals do not matter: κητη finds κήτη. "
   "End a word with * to match every word that starts with it: ποιε* finds ποιεῖν and ποιεῖτε. Several words find the verses that have all of them. "
   "A lemma finds every form of the word: λέγω finds εἶπεν. English is searched in the chapters translated so far, word for word: sea monster* finds the sea monsters.</p>\n"
   "<div id=\"results\" aria-live=\"polite\"></div>\n"
   "<noscript><p>Search needs JavaScript.</p></noscript>\n"
   "</body></html>\n"))

(define (main args)
  (when (or (member "-h" args) (member "--help" args))
    (usage (current-output-port))
    (exit 0))
  (unless (null? (cdr args))
    (usage (current-error-port))
    (exit 2))
  (let ((problem (sqlite3-problem)))
    (when problem
      (format (current-error-port) "gsb-site: ~a~%" problem)
      (exit 1)))
  (unless (and (file-exists? %db) (file-exists? %gz))
    (format (current-error-port) "gsb-site: ~a (or the published ~a) is missing; run `make gsb/db`~%" %db %gz)
    (exit 1))
  (let* ((books (load-books))
         (glosses (load-glosses))
         (data (string-append %out "/data/"))
         (hashes (book-hashes))
         (renderer (renderer-key books)))
    (emit (string-append %out "/index.html") (landing-html))
    (emit (string-append %out "/text/index.html") (reading-html books (load-readable)))
    (emit (string-append %out "/study/index.html") (study-index-html books))
    (emit (string-append %out "/study/concordance/index.html") (concordance-page-html glosses))
    (emit (string-append %out "/study/search/index.html") (search-page-html))
    (emit (string-append %out "/study/listen/index.html") (listen-page-html))
    (emit (string-append data "index.html") (data-html books))
    (emit (string-append data "schema.sql") (meta "schema"))
    ;; One page and two data files per book with Greek; skipped while the
    ;; book's rows and the renderer are what the page was made from.
    (for-each
     (lambda (b)
       (when (pair? (book-verses b))
         (let* ((id (book-field b 'id))
                (page (string-append %out "/study/" (book-field b 'slug) "/index.html"))
                (tsv-path (string-append data (book-stem b) ".tsv"))
                (json-path (string-append data "translation/" (book-stem b) ".json"))
                (translated (> (assq-ref (book-progress id) 'literal) 0))
                (key (and (hash-ref hashes id) (string-append renderer "-" (hash-ref hashes id)))))
           (unless (and key (equal? (page-key page) key) (file-exists? tsv-path)
                        (or (not translated) (file-exists? json-path)))
             (let ((book (with-words b))
                   (trans (load-translation id)))
               (emit page (book-page-html books book trans (load-notes id) (or key "none")))
               (emit tsv-path (greek-tsv book))
               (when translated (emit json-path (translation-json book trans))))))))
     books)
    (emit (string-append data "strongs.tsv")
          (tsv '("strong" "lemma" "strongs_headword" "gloss" "definition" "definition_source")
               (q "SELECT strong, ifnull(lemma,''), ifnull(strongs_headword,''), ifnull(gloss,''), ifnull(definition,''), ifnull(definition_source,'') FROM lexicon ORDER BY rowid")))
    ;; The popup's play buttons: per Old Testament book, each word and lemma as
    ;; printed whose audio file exists (make gsb/audio), with its IPA.
    (let ((by-book (group-by car (filter (lambda (r) (file-exists? (string-append %audio (fourth r))))
                                         (q "SELECT x.book, k.text, p.ipa, p.audio
                                             FROM (SELECT DISTINCT book, word AS t FROM words
                                                   UNION SELECT DISTINCT book, lemma FROM words WHERE lemma IS NOT NULL) x
                                             JOIN books b ON b.id = x.book AND b.testament = 'OT'
                                             JOIN pronunciation_keys k ON k.text = x.t
                                             JOIN pronunciations p ON p.spelling = k.spelling
                                             ORDER BY x.book, k.text")))))
      (for-each
       (lambda (b)
         (let ((rows (hash-ref by-book (book-field b 'id))))
           (when rows
             (emit (string-append data "audio/" (book-stem b) ".tsv")
                   (tsv '("text" "ipa" "audio") (map cdr rows))))))
       books))
    (let ((old (string-append data "pronunciations.tsv")))   ; before 2026-11-29: one file for all lemmas
      (when (file-exists? old) (delete-file old)))
    (search-index! data hashes renderer)
    (emit (string-append data "glosses.json") (glosses-json glosses))))

(main (command-line))
