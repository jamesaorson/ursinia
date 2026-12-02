A paragraph before the break.

---

A paragraph after the break.

***

Asterisks work too.

___

So do underscores.

- - -

Spaced dashes are a break, not a list item.

* * *

Spaced asterisks are a break, not a list item.

----------

More than three characters is still one break.

Mixed runs are not breaks, so a line of -*- stays a paragraph.

Only two dashes is not a break either, so -- stays a paragraph.

- A real list item
- Another real list item

---

A fenced block keeps its dashes verbatim:

```text
---
not a break in here
```

| Column | Other |
| ------ | ----- |
| a      | b     |

A table delimiter row is not mistaken for a break.
