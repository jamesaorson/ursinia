;; Copyright (C) 2026
;;
;; Checks for (scripts lib gsb-koine): the Imperial Koine sound rules, stress,
;; espeak-ng phonemes and audio file names. Run by `make test`.

(use-modules (scripts lib gsb-koine))

(fluid-set! %default-port-encoding "UTF-8")

(define failures 0)
(define (check what got want)
  (unless (equal? got want)
    (set! failures (+ failures 1))
    (format #t "FAIL ~a:~%  got  ~s~%  want ~s~%" what got want)))

(define (ipa . ls) (map koine-ipa ls))

;; Vowels: length lost, αι ɛ, ει i, η e, οι υ y, ου u, iota subscript silent.
(check "vowels" (ipa "θεός" "ἡμέρα" "χείρ" "ποιέω" "οὐρανός" "ᾄδω" "καί")
       '("θɛˈos" "eˈmɛra" "xir" "pyˈɛo" "uraˈnos" "ˈaðo" "kɛ"))
;; αυ ευ: v, f before a voiceless consonant; a breathing or accent on the
;; first vowel, or a diaeresis on the second, splits the pair.
(check "αυ ευ" (ipa "αὐτός" "εὐλογέω" "πνεῦμα" "εὐχαριστέω" "ἀυτμή" "προΐστημι" "Μωυσῆς")
       '("afˈtos" "ɛvloˈʝɛo" "ˈpnɛvma" "ɛfxariˈstɛo" "ayˈtme" "proˈistemi" "moyˈses"))
;; Consonants: fricatives, γ ʝ before a front vowel, γ + velar ŋ, σ z before
;; a voiced consonant, doubled consonants said once, no h.
(check "consonants" (ipa "ἄγγελος" "ἐγκαταλείπω" "γῆ" "κόσμος" "θάλασσα" "ψυχή" "ἐχθρός" "λαμβάνω" "Ἰσραήλ" "υἱός")
       '("ˈaŋgɛlos" "ɛŋkataˈlipo" "ʝe" "ˈkozmos" "ˈθalasa" "psyˈxe" "ɛxˈθros" "lamˈvano" "izraˈel" "yiˈos"))
;; An unaccented word of several syllables is stressed on its last.
(check "default stress" (koine-ipa "Αβρααμ") "avraˈam")
;; Homonym numbers and optional endings are not said; numerals are not words.
(check "said" (map koine-lemma '("μήν (II)" "ἔξεστι(ν)" "σνʹ" "μαράνα θᾶ")) '("μήν" "ἔξεστι" #f "μαράνα θᾶ"))
(check "two words" (koine-ipa "μαράνα θᾶ") "maˈrana θa")
;; espeak-ng phonemes (grc voice): a one-syllable word is marked stressed.
(check "espeak" (map koine-espeak '("ἀρχή" "ἄνθρωπος" "γῆ" "εὐφραίνω")) '("ar'xe" "'anTropos" "'je" "E'frEno"))
;; File names: the key in ASCII, every mark kept apart.
(check "file names" (map koine-audio-name '("ἀρχή" "Ἰσραήλ" "μήν (I)" "μήν (II)" "μαράνα θᾶ" "σνʹ"))
       '("a1rxh3.mp3" "i1srah3l.mp3" "mh3n.mp3" "mh3n.mp3" "mara3na-qa5.mp3" #f))
(check "names differ" (equal? (koine-audio-name "ἄρχω") (koine-audio-name "ἀρχῶ")) #f)

;; Keys: printed words and lemmas meet: lowercase, grave as acute, σ for ς,
;; no elision mark.
(check "keys" (map koine-key '("Θεὸς" "θεός" "κατ’" "ΕΝ" "μήν (II)" "σνʹ"))
       '("θεόσ" "θεόσ" "κατ" "εν" "μήν" #f))
(check "same file" (map koine-audio-name '("θεὸς" "Θεός")) '("qeo3s.mp3" "qeo3s.mp3"))
;; A second accent thrown back by an enclitic is not a second stress.
(check "enclitic accent" (map koine-ipa '("σπέρματός" "ἄνθρωπός")) '("ˈspɛrmatos" "ˈanθropos"))
;; Word forms.
(check "forms" (map koine-ipa '("κήτη" "ἐποίησεν" "καὶ")) '("ˈkete" "ɛˈpyesɛn" "kɛ"))

(if (zero? failures)
    (format #t "gsb-koine: all checks pass~%")
    (begin (format #t "gsb-koine: ~a check(s) failed~%" failures) (exit 1)))
