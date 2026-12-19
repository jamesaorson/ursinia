# AGENTS.md

All `.md` files in this `scripture-readings/` folder (and its chapter subfolders) should follow the same structure.

## Required Folder and File Naming

1. Chapter subfolders should follow this pattern:
1. `<book-number>-<book-name>`
1. Use a two-digit, zero-padded canonical book number (for example, `08` for Ruth).
1. Use lowercase book names with hyphens between words.
1. Example: `08-ruth`.
1. Reading pages in those folders use a folder-per-reading layout:
1. `<reading-slug>/index.md`
1. Use lowercase book names with hyphens between words.
1. Use Arabic numerals for chapter numbers.
1. Zero-pad chapter numbers based on the total chapter count of that biblical book.
   1. The padding width is the number of digits in the book's total chapter count.
   1. Examples:
      1. Ruth has 4 chapters (width 1\): `ruth-1/index.md`, `ruth-3/index.md`.
      1. John has 21 chapters (width 2\): `john-09/index.md`, `john-21/index.md`.
      1. Psalms has 150 chapters (width 3\): `psalms-001/index.md`, `psalms-150/index.md`.
1. If a reading is not a full chapter and instead covers a verse range, use this segment format for the passage part: `<chapter>_<starting-verse>-<ending-verse>`.
1. Examples: `john-18_28-19_16a/index.md`, `acts-03_1-04_31/index.md`.

## Required File Structure

1. Start with YAML frontmatter wrapped by `---` lines.
1. Include the `# YYYY-MM-DD` marker line above `date`.
1. Include these keys in this order:
   1. `title` (always `Scripture Reading` — rendered as `<h1>`)
   1. `subtitle` (`<Book Chapter - Short Theme>` — rendered as `<h2>` and used in directory indexes and prev/next navigation)
   1. `date`
   1. `author`
   1. `tags` (as a YAML list)
1. Close frontmatter with `---`.
1. Add a blank line.
1. Write the body content as a numbered outline using Markdown ordered lists (including nested numbered points where needed).

## Frontmatter Template

```yaml
---
title: Scripture Reading
subtitle: <Book Chapter - Short Theme>
# YYYY-MM-DD
date: <YYYY-MM-DD>
author: James Orson
tags:
  - <BookName>
---
```

## Content Pattern

- Use theological/exegetical notes in ordered-list outline form.
- Prefer `1.` style numbering for all list levels, consistent with existing Ruth files.
- Keep line wrapping readable for long points.
