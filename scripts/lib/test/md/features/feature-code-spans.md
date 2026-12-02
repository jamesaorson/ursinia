A single backtick pair makes `inline code`.

Several spans in one line: `foo`, `bar` and `baz`.

Inline code is verbatim, so `**not bold**`, `_not italic_` and
`[not a link](/nowhere)` all stay literal.

Markup still works around a span: **bold `code` bold** and
[a link with `code` in it](/somewhere).

A double-backtick span can hold a backtick: ``a ` b``.

Padding is stripped when it brackets the content: `` padded ``.

A lone backtick is written `` ` `` with padding.

A run of a different length cannot close a span, so ``one `two` three`` is one span.

An unmatched ` backtick is left alone as literal text.

HTML inside a span is escaped: `<div class="x">` and `a & b`.

Scripture and confession autolinks do not fire inside spans: `Romans 1:16`, `LBCF 23.4`.

## A Heading With `code` In It

- A list item with `code`
- Another with `more code`
