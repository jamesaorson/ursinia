---
title: Ursinia - Brenton Septuagint
---

- [Full text](/bible/versions/brenton/text/)

## Self-Hosted (downloads a file)

- [Brenton Septuagint - Source](/assets/bible/data/versions/brenton.txt)

## Notes

Sir Lancelot Charles Lee Brenton's 1851 English translation of the Greek
Septuagint (LXX) is in the public domain. The plain-text source is derived from
[eBible.org's `eng-Brenton` Verse-Per-Line archive](https://ebible.org/Scriptures/eng-Brenton_vpl.zip)
(52 books, 28,616 verses).

### Book Order and Versification

- Overlapping Old Testament books reuse the same anchors as BSB and KJV (for
  example `#genesis-1-1`, `#1-samuel-3-10`, `#psalm-1-1`, and
  `#song-of-solomon-1-1`).
- Septuagint book divisions and numbering are preserved: `Ezra` combines Ezra
  (chapters 1–10) and Nehemiah (chapters 11–23), `Psalm` uses LXX numbering and
  includes Psalm 151, `Esther` and `Daniel` include the Greek additions, and
  Proverbs 30 is placed inside chapter 24.
- Fourteen deuterocanonical books are included: Tobit, Judith, Wisdom of
  Solomon, Sirach, Baruch, Epistle of Jeremy, Susanna, Bel and the Dragon,
  1–4 Maccabees, 1 Esdras, and Prayer of Manasseh.
- Lettered verses (such as `1KI 2:35a` and `ESG 1:1b`) keep their letter suffix
  so every verse has a unique anchor ID.

### Text Normalization

Because the site's markdown renderer cannot escape square brackets, the source
brackets (`[` and `]`, 8,931 pairs covering USFM `\add` supplied words,
editorial brackets, and the empty `[][]` marker in Lamentations 1:1) are removed
while keeping all enclosed text. A single missing space before a supplied word
in Ezekiel 11:7 (`this[city]` -> `this city`) is restored, consecutive spaces
are collapsed, and trailing whitespace is trimmed.
