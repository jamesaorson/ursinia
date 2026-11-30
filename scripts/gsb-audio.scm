;; Copyright (C) 2026
;;
;; Make the Greek Source Bible's word audio (gsb/audio/README.md): one MP3
;; per spelling of a Septuagint word or lemma, in Imperial Koine
;; pronunciation, under assets/bible/gsb/audio/word/. What to say comes from the database's
;; pronunciations table (scripts/lib/gsb-koine.scm, loaded by make gsb/db);
;; espeak-ng says it from phonemes and ffmpeg encodes it.
;;
;; gsb/audio/words.tsv records what each file was made from (phonemes and
;; settings). A file is made again only when that changes, and a file no
;; spelling uses any more is deleted, so the run is incremental and the files
;; stay the same from one run to the next.
;;
;;   ./scripts/gsb-audio.sh          make missing or changed files
;;   ./scripts/gsb-audio.sh check    fail if a file is missing, stale or extra
;;   ./scripts/gsb-audio.sh say WORD...  print the IPA, phonemes and file of a word or lemma
;;
;; Needs espeak-ng (with its grc voice) and ffmpeg built with libmp3lame.

(use-modules (scripts lib gsb-db)
             (scripts lib gsb-koine)
             (ice-9 format)
             (ice-9 ftw)
             (ice-9 match)
             (ice-9 rdelim)
             (ice-9 threads)
             (srfi srfi-1)
             (srfi srfi-13))

(fluid-set! %default-port-encoding "UTF-8")

(define %db "build/gsb/gsb.sqlite")
(define %dir "assets/bible/gsb/audio/word/")
(define %manifest "gsb/audio/words.tsv")

;; Changing any of these remakes every file (they are recorded per file).
(define %voice "grc")      ; espeak-ng's Ancient Greek voice: its phoneme table has ü, ɛ, ɣ, ð, θ
(define %speed "115")      ; words per minute: slow enough to hear each sound
(define %pitch "45")
(define %settings
  (string-append "espeak-ng -v " %voice " -s " %speed " -p " %pitch
                 "; mp3 mono 22050 Hz 32 kbit/s, silence trimmed, 50 ms lead-in"))

(define (say . args) (apply format (current-error-port) args))

(define (pronunciations)
  "Rows (audio spelling espeak ipa), one per audio file, sorted by file."
  (unless (file-exists? %db)
    (say "gsb-audio: ~a is missing; run `make gsb/db` first~%" %db)
    (exit 1))
  (sql-query %db "SELECT audio, spelling, espeak, ipa FROM pronunciations ORDER BY audio"))

(define (read-manifest)
  "Hash file name -> (espeak settings)."
  (let ((h (make-hash-table)))
    (when (file-exists? %manifest)
      (call-with-input-file %manifest
        (lambda (port)
          (read-line port)
          (let loop ()
            (let ((l (read-line port)))
              (unless (eof-object? l)
                (match (string-split l #\tab)
                  ((audio said espeak ipa settings) (hash-set! h audio (list espeak settings)))
                  (_ #f))
                (loop)))))))
    h))

(define (write-manifest rows)
  (let ((tmp (string-append %manifest ".tmp")))
    (call-with-output-file tmp
      (lambda (port)
        (display "audio\tspelling\tespeak\tipa\tsettings\n" port)
        (for-each (lambda (r) (format port "~a\t~a\t~a\t~a\t~a~%" (first r) (second r) (third r) (fourth r) %settings)) rows)))
    (rename-file tmp %manifest)))

(define (audio-files)
  (if (file-exists? %dir)
      (filter (lambda (f) (string-suffix? ".mp3" f)) (scandir %dir))
      '()))

(define (current? manifest r)
  (and (file-exists? (string-append %dir (first r)))
       (equal? (hash-ref manifest (first r)) (list (third r) %settings))))

(define (synthesize r)
  "Make the file for row R; #t on success."
  (match r
    ((audio said espeak ipa)
     (let* ((out (string-append %dir audio))
            (wav (string-append out ".wav"))
            (tmp (string-append out ".tmp.mp3"))
            (ok (and (zero? (system* "espeak-ng" "-v" %voice "-s" %speed "-p" %pitch "-w" wav
                                     (string-append "[[" espeak "]]")))
                     (zero? (system* "ffmpeg" "-nostdin" "-v" "error" "-y" "-i" wav
                                     "-af" (string-append
                                            "silenceremove=start_periods=1:start_threshold=-50dB,"
                                            "areverse,silenceremove=start_periods=1:start_threshold=-50dB,areverse,"
                                            "adelay=50:all=1")
                                     "-ac" "1" "-ar" "22050" "-c:a" "libmp3lame" "-b:a" "32k"
                                     "-fflags" "+bitexact" "-flags:a" "+bitexact" "-map_metadata" "-1"
                                     "-id3v2_version" "0" "-write_xing" "0" "-f" "mp3" tmp)))))
       (when (file-exists? wav) (delete-file wav))
       (if ok
           (rename-file tmp out)
           (begin (when (file-exists? tmp) (delete-file tmp))
                  (say "gsb-audio: failed: ~a (~a, [[~a]])~%" audio said espeak)))
       ok))))

(define (tools-problem)
  (cond
   ((not (zero? (status:exit-val (system "espeak-ng --version >/dev/null 2>&1"))))
    "espeak-ng not found; install it (apt-get install espeak-ng / brew install espeak-ng)")
   ((not (zero? (status:exit-val (system "ffmpeg -hide_banner -encoders 2>/dev/null | grep -q libmp3lame"))))
    "ffmpeg with libmp3lame not found; install ffmpeg")
   (else #f)))

(define (generate)
  (let ((problem (tools-problem)))
    (when problem (say "gsb-audio: ~a~%" problem) (exit 1)))
  (let* ((rows (pronunciations))
         (manifest (read-manifest))
         (todo (remove (lambda (r) (current? manifest r)) rows))
         (wanted (let ((h (make-hash-table))) (for-each (lambda (r) (hash-set! h (first r) #t)) rows) h))
         (extra (remove (lambda (f) (hash-ref wanted f)) (audio-files)))
         (done 0)
         (lock (make-mutex)))
    (let mk ((d (string-trim-right %dir #\/)))
      (unless (file-exists? d) (mk (dirname d)) (mkdir d)))
    (for-each (lambda (f) (delete-file (string-append %dir f))) extra)
    (say "gsb-audio: ~a files, ~a to make, ~a removed~%" (length rows) (length todo) (length extra))
    (let ((failed (filter-map
                   (lambda (r ok) (and (not ok) r))
                   todo
                   (n-par-map (max 1 (current-processor-count))
                              (lambda (r)
                                (let ((ok (synthesize r)))
                                  (with-mutex lock
                                    (set! done (+ done 1))
                                    (when (zero? (modulo done 500)) (say "gsb-audio: ~a/~a~%" done (length todo))))
                                  ok))
                              todo))))
      ;; the manifest lists only files that were made
      (write-manifest (remove (lambda (r) (member r failed)) rows))
      (unless (null? failed)
        (say "gsb-audio: ~a file(s) failed~%" (length failed))
        (exit 1)))))

(define (check)
  (let* ((rows (pronunciations))
         (manifest (read-manifest))
         (stale (remove (lambda (r) (current? manifest r)) rows))
         (wanted (let ((h (make-hash-table))) (for-each (lambda (r) (hash-set! h (first r) #t)) rows) h))
         (extra (remove (lambda (f) (hash-ref wanted f)) (audio-files))))
    (for-each (lambda (r) (say "missing or stale: ~a (~a)~%" (first r) (second r))) (take stale (min 20 (length stale))))
    (for-each (lambda (f) (say "no spelling uses: ~a~%" f)) (take extra (min 20 (length extra))))
    (if (and (null? stale) (null? extra))
        (say "gsb-audio: ~a files, all current~%" (length rows))
        (begin (say "gsb-audio: ~a missing or stale, ~a extra; run `make gsb/audio`~%" (length stale) (length extra))
               (exit 1)))))

(match (cdr (command-line))
  (() (generate))
  (("check") (check))
  (("say" lemmas ..1)
   (for-each (lambda (l) (format #t "~a\t~a\t[[~a]]\t~a~%" l (or (koine-ipa l) "-") (or (koine-espeak l) "-") (or (koine-audio-name l) "-")))
             lemmas))
  (_ (say "usage: gsb-audio.sh [check | say LEMMA...]~%") (exit 2)))
