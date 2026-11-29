;; Copyright (C) 2026
;;
;; Imperial Koine pronunciation of Greek lemmas, for the Greek Source Bible's
;; lemma audio (gsb/audio/README.md). A lemma as printed (polytonic, NFC) is
;; turned into phones by the sound rules of Greek around the first century AD,
;; following the reconstruction in Horrocks, Greek: A History of the Language
;; and its Speakers (2nd ed., 2010), ch. 6, Gignac, A Grammar of the Greek
;; Papyri of the Roman and Byzantine Periods I (1976), and Buth's "Koine era"
;; teaching pronunciation:
;;
;;   vowels        α a, ε αι ɛ, η e, ι ει i, ο ω o, ου u, υ οι y
;;                 (length lost; iota subscript silent; diaeresis splits a pair)
;;   αυ ευ ηυ      av ɛv ev, af ɛf ef before a voiceless consonant
;;   consonants    β v, γ ɣ (ʝ before a front vowel), δ ð, ζ z, θ θ, φ f,
;;                 χ x, κ k, π p, τ t, ξ ks, ψ ps,
;;                 λ l, μ m, ν n, ρ r, σ s (z before a voiced consonant)
;;   γγ γκ γξ γχ   ŋg ŋk ŋks ŋx
;;   breathing     rough breathing silent (h was lost)
;;   doubled       a doubled consonant is said once
;;   accent        a stress accent on the syllable bearing the written accent;
;;                 an unaccented word of several syllables is stressed on its
;;                 last (most unaccented lemmas are Hebrew names, which Greek
;;                 readers stressed on the last syllable)
;;
;; Each phone is a pair of IPA and the espeak-ng phoneme mnemonic (voice
;; `grc`) that says it. Pure functions; tested by scripts/lib/test/gsb-koine.

(define-module (scripts lib gsb-koine)
  #:use-module (ice-9 match)
  #:use-module (ice-9 regex)
  #:use-module (srfi srfi-1)
  #:use-module (srfi srfi-13)
  #:export (koine-lemma
            koine-key
            koine-words
            koine-ipa
            koine-espeak
            koine-audio-name))

;;; Letters ------------------------------------------------------------------

;; A letter is (base . marks): base a lowercase Greek letter, marks a list of
;; symbols among acute grave circumflex diaeresis iota smooth rough.
(define %marks
  `((#\x0301 . accent) (#\x0300 . accent) (#\x0342 . accent)
    (#\x0308 . diaeresis) (#\x0345 . iota) (#\x0313 . smooth) (#\x0314 . rough)))

(define (koine-lemma lemma)
  "The part of LEMMA that is said: the homonym number \" (II)\" and an optional
ending \"(ν)\" dropped. #f when what is left is not Greek letters and spaces
(a numeral such as σνʹ)."
  (let* ((s (regexp-substitute/global #f " *\\([IVX]+\\)$" lemma 'pre 'post))
         (s (regexp-substitute/global #f "\\([^)]*\\)" s 'pre 'post))
         (s (string-trim-both s))
         (d (string-normalize-nfd s)))
    (and (not (string-null? s))
         (string-every (lambda (c) (or (char=? c #\space) (greek-letter? c) (assv c %marks))) d)
         (string-any greek-letter? d)
         s)))

(define (koine-key s)
  "The spelling S (a lemma or a word as printed) is said and filed under:
koine-lemma's said part, without an elision mark, lowercase, grave as acute,
final sigma as σ. Spellings with the same key sound the same and share one
audio file. #f when S is not said (a numeral)."
  (let ((said (koine-lemma (string-delete (lambda (c) (memv c '(#\x2019 #\x02BC #\x1FBD #\'))) s))))
    (and said
         (string-normalize-nfc
          (string-map (lambda (c) (case c ((#\x0300) #\x0301) ((#\x03C2) #\x03C3) (else c)))
                      (string-normalize-nfd (string-downcase said)))))))

(define (greek-letter? c)
  (let ((i (char->integer c)))
    (or (<= #x03B1 i #x03C9) (<= #x0391 i #x03A9) (= i #x03C2))))

(define (letters word)
  "WORD (one word, no spaces) as a list of letters."
  (let loop ((cs (string->list (string-normalize-nfd word))) (acc '()))
    (match cs
      (() (reverse acc))
      ((c . rest)
       (cond
        ((assv c %marks)
         => (lambda (m)
              (if (null? acc)
                  (loop rest acc)
                  (loop rest (cons (cons (car (car acc)) (cons (cdr m) (cdr (car acc)))) (cdr acc))))))
        (else (loop rest (cons (list (if (char=? c #\x03C2) #\x03C3 (char-downcase c))) acc))))))))

(define (base l) (car l))
(define (mark? l m) (memq m (cdr l)))

;;; Phones -------------------------------------------------------------------

;; A phone: (ipa espeak kind) with kind vowel or consonant; a vowel may also
;; carry stress, as (ipa espeak vowel stressed).
(define (V ipa es) (list ipa es 'vowel))
(define (C ipa es) (list ipa es 'consonant))
(define (phone-ipa p) (first p))
(define (phone-es p) (second p))
(define (vowel? p) (eq? (third p) 'vowel))
(define (stressed? p) (and (vowel? p) (= (length p) 4)))
(define (stress p) (if (vowel? p) (list (first p) (second p) 'vowel 'stressed) p))

(define a (V "a" "a")) (define ɛ (V "ɛ" "E")) (define e (V "e" "e")) (define i (V "i" "i"))
(define o (V "o" "o")) (define u (V "u" "u")) (define y (V "y" "y"))

(define (front? p) (and p (vowel? p) (member (phone-ipa p) '("i" "e" "ɛ" "y"))))
(define %voiceless '("p" "t" "k" "f" "θ" "x" "s"))
(define %voiced '("v" "ɣ" "ʝ" "ð" "z" "m" "n" "l" "r" "ŋ" "g"))

(define %single
  `((#\α . ,a) (#\ε . ,ɛ) (#\η . ,e) (#\ι . ,i) (#\ο . ,o) (#\ω . ,o) (#\υ . ,y)))

(define %pairs
  `(("αι" . ,ɛ) ("ει" . ,i) ("οι" . ,y) ("ου" . ,u)))

(define (word-phones word)
  "The phones of one word, stress marked."
  (let loop ((ls (letters word)) (acc '()))
    (define (accented? . xs) (any (lambda (l) (mark? l 'accent)) xs))
    (define (push p accent) (cons (if accent (stress p) p) acc))
    (match ls
      (() (finish (reverse acc)))
      ((l1 l2 . rest)
       (=> next)
       ;; vowel pairs: not when the second letter carries a diaeresis or the
       ;; first a breathing or accent (those sit on the second of a pair)
       (let ((pair (string (base l1) (base l2))))
         (cond
          ((or (mark? l2 (quote diaeresis)) (mark? l1 (quote accent)) (mark? l1 (quote smooth)) (mark? l1 (quote rough))) (next))
          ((assoc pair %pairs)
           => (lambda (p) (loop rest (push (cdr p) (accented? l1 l2)))))
          ((member pair '("αυ" "ευ" "ηυ"))
           (loop rest (cons (C "v" "v")
                            (push (if (char=? (base l1) #\α) a (if (char=? (base l1) #\ε) ɛ e))
                                  (accented? l1 l2)))))
          ((string=? pair "υι")
           (loop rest (cons (if (accented? l2) (stress i) i) (push y (accented? l1)))))
          (else (next)))))
      ((l . rest)
       (let ((c (base l)))
         (cond
          ((assv c %single) => (lambda (p) (loop rest (push (cdr p) (accented? l)))))
          (else
           (loop rest
                 (append (reverse (consonant c)) acc)))))))))

(define (consonant c)
  (case c
    ((#\β) (list (C "v" "v")))
    ((#\γ) (list (C "ɣ" "Q")))
    ((#\δ) (list (C "ð" "D")))
    ((#\ζ) (list (C "z" "z")))
    ((#\θ) (list (C "θ" "T")))
    ((#\κ) (list (C "k" "k")))
    ((#\λ) (list (C "l" "l")))
    ((#\μ) (list (C "m" "m")))
    ((#\ν) (list (C "n" "n")))
    ((#\ξ) (list (C "k" "k") (C "s" "s")))
    ((#\π) (list (C "p" "p")))
    ((#\ρ) (list (C "r" "r")))
    ((#\σ) (list (C "s" "s")))
    ((#\τ) (list (C "t" "t")))
    ((#\φ) (list (C "f" "f")))
    ((#\χ) (list (C "x" "x")))
    ((#\ψ) (list (C "p" "p") (C "s" "s")))
    (else '())))

(define (finish phones)
  "Context rules over a word's phones, then the default stress."
  (let* ((v (list->vector phones))
         (n (vector-length v))
         (at (lambda (k) (and (< -1 k n) (vector-ref v k)))))
    (do ((k 0 (+ k 1))) ((= k n))
      (let ((p (at k)) (next (at (+ k 1))))
        (match (phone-ipa p)
          ;; γ before a velar: ŋ, and a second γ after it is the stop g
          ("ɣ" (cond ((and next (member (phone-ipa next) '("ɣ" "k" "x")))
                      (vector-set! v k (C "ŋ" "N"))
                      (when (equal? (phone-ipa next) "ɣ")
                        (vector-set! v (+ k 1) (C "g" "g"))))
                     ((front? next) (vector-set! v k (C "ʝ" "j")))))
          ("s" (when (and next (member (phone-ipa next) %voiced)) (vector-set! v k (C "z" "z"))))
          ;; the v of αυ ευ ηυ: f before a voiceless consonant
          ("v" (when (and (> k 0) (vowel? (at (- k 1))) next (member (phone-ipa next) %voiceless)
                          (not (vowel? next)))
                 (vector-set! v k (C "f" "f"))))
          (_ #f))))
    (let* ((ps (vector->list v))
           ;; a doubled consonant is said once
           (ps (let dedupe ((ps ps) (acc '()))
                 (match ps
                   (() (reverse acc))
                   ((p . rest)
                    (if (and (pair? acc) (not (vowel? p)) (not (vowel? (car acc)))
                             (equal? (phone-ipa p) (phone-ipa (car acc))))
                        (dedupe rest acc)
                        (dedupe rest (cons p acc))))))))
      (cond
       ;; a second written accent is an enclitic's, thrown back onto this
       ;; word (σπέρματός): the word's own stress is the first
       ((> (count stressed? ps) 1)
        (let ((first-v (list-index stressed? ps)))
          (map (lambda (p k) (if (and (stressed? p) (> k first-v)) (list (first p) (second p) 'vowel) p))
               ps (iota (length ps)))))
       ((or (any stressed? ps) (< (count vowel? ps) 2))
        ps)
       (else
        (let ((last-v (last (filter-map (lambda (p k) (and (vowel? p) k)) ps (iota (length ps))))))
          (map (lambda (p k) (if (= k last-v) (stress p) p)) ps (iota (length ps)))))))))

(define (koine-words lemma)
  "The phones of each word of LEMMA (a lemma or a printed word; a list of
lists), or #f when it is not said (see koine-key)."
  (let ((s (koine-key lemma)))
    (and s (map word-phones (remove string-null? (string-split s #\space))))))

;;; Output -------------------------------------------------------------------

(define %onsets
  ;; consonant pairs that begin a syllable (Greek words begin with them)
  '(("p" "r") ("p" "l") ("p" "n") ("p" "s") ("t" "r") ("t" "l") ("k" "r") ("k" "l") ("k" "n") ("k" "s")
    ("k" "t") ("p" "t") ("f" "r") ("f" "l") ("f" "θ") ("θ" "r") ("θ" "l") ("θ" "n") ("x" "r") ("x" "l")
    ("x" "θ") ("v" "r") ("v" "l") ("ɣ" "r") ("ɣ" "l") ("ɣ" "n") ("ð" "r") ("m" "n") ("t" "m")
    ("s" "p") ("s" "t") ("s" "k") ("s" "f") ("s" "θ") ("s" "x") ("s" "m") ("z" "m") ("z" "v")))

(define (syllable-starts ps)
  "Indexes in PS where a syllable begins (the first is 0)."
  (let* ((v (list->vector ps)) (n (vector-length v))
         (vowels (filter (lambda (k) (vowel? (vector-ref v k))) (iota n))))
    (if (null? vowels)
        '(0)
        (cons 0
              (map (lambda (prev cur)
                     ;; consonants between two vowels: the onset is the longest
                     ;; tail of them that can begin a word (one, or a known pair,
                     ;; or s + pair)
                     (let* ((cs (map (lambda (k) (phone-ipa (vector-ref v k))) (iota (- cur prev 1) (+ prev 1))))
                            (len (length cs)))
                       (cond
                        ((= len 0) cur)
                        ((and (>= len 3) (member (list-tail cs (- len 3)) '(("s" "t" "r") ("s" "p" "r") ("s" "k" "l")))) (- cur 3))
                        ((and (>= len 2) (member (list-tail cs (- len 2)) %onsets)) (- cur 2))
                        (else (- cur 1)))))
                   (drop-right vowels 1) (cdr vowels))))))

(define (render ps stress-mark get)
  (let ((starts (syllable-starts ps)))
    (string-concatenate
     (map (lambda (p k)
            (string-append
             (if (and (memv k starts)
                      (let ((end (or (find (lambda (s) (> s k)) starts) (length ps))))
                        (any stressed? (take (drop ps k) (- end k))))
                      (> (count vowel? ps) 1))
                 stress-mark
                 "")
             (get p)))
          ps (iota (length ps))))))

(define (koine-ipa lemma)
  "LEMMA in IPA, a stressed syllable marked ˈ (only in words of several
syllables), or #f."
  (let ((ws (koine-words lemma)))
    (and ws (string-join (map (lambda (ps) (render ps "ˈ" phone-ipa)) ws) " "))))

(define (koine-espeak lemma)
  "LEMMA as espeak-ng phoneme input for the grc voice (without the [[ ]]),
or #f. A single syllable is marked stressed so it is said in full."
  (let ((ws (koine-words lemma)))
    (and ws (string-join (map (lambda (ps)
                                (if (> (count vowel? ps) 1)
                                    (render ps "'" phone-es)
                                    (string-append "'" (string-concatenate (map phone-es ps)))))
                              ws)
                         " "))))

;;; File names ---------------------------------------------------------------

;; The audio file of a spelling is named by its key (koine-key) in ASCII,
;; keeping every letter and mark apart, so two keys never share a name: the
;; letters as in Beta Code (lowercase; keys have no capitals and no final ς)
;; and the marks as digits.
(define %beta
  '((#\α . "a") (#\β . "b") (#\γ . "g") (#\δ . "d") (#\ε . "e") (#\ζ . "z") (#\η . "h") (#\θ . "q")
    (#\ι . "i") (#\κ . "k") (#\λ . "l") (#\μ . "m") (#\ν . "n") (#\ξ . "c") (#\ο . "o") (#\π . "p")
    (#\ρ . "r") (#\σ . "s") (#\τ . "t") (#\υ . "u") (#\φ . "f") (#\χ . "x") (#\ψ . "y") (#\ω . "w")
    (#\x0313 . "1") (#\x0314 . "2") (#\x0301 . "3") (#\x0342 . "5") (#\x0308 . "6") (#\x0345 . "7")
    (#\space . "-")))

(define (koine-audio-name spelling)
  "The file name (without directory) of SPELLING's audio, a lemma or a
printed word: its key (koine-key) in ASCII, plus .mp3; #f when it is not
said."
  (let ((k (koine-key spelling)))
    (and k
         (string-append
          (string-concatenate
           (map (lambda (c) (or (assv-ref %beta c) (string-append "x" (number->string (char->integer c) 16))))
                (string->list (string-normalize-nfd k))))
          ".mp3"))))
