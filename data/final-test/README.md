# Final test: "no violation" cases

**For one final test of the finished version. Do not look at how a prompt, model, formula or weight does on
these cases before that, and do not change anything because of them.** The 100 test cases have only 15
"no violation" judgments, too few to compare formulas on. These are there for that comparison.

32 Article 10 judgments that found no violation, from 21 January 1999 to 8 October 2026. Two are from 2025 or later.

| File | Holds |
|---|---|
| `ids.txt`, `cases.csv` | the cases, newest first, without outcomes |
| `outcomes.csv` | the Court's outcomes, kept apart |
| `cases/<id>.json` | the case as `CaseLoader` reads it, with `"outcome": null` |
| `paragraphs/<id>.json` | each side's submissions as whole paragraphs, before they are cut at about 450 characters |

They are not in `data/cases`, so no ordinary run picks them up. The folder's name and this file still give the
outcome away: every case here ended in "no violation". Accuracy on them alone means nothing, since always
answering "no violation" would score 100%. Report it next to the "violation" cases, and keep plain accuracy on
the original 85/15 mix.

## How they were chosen

`tools/build_hudoc_final.py` goes through HUDOC's "no violation" judgments, newest first. The words are the
judgments' own, taken by rules, with no model. It leaves out every case in `data/cases` (the 100 test cases, the
40 training cases, the model-score cases and the older ones) and any judgment from the same dispute as one.

The `rules` column says how each case got in:

- `same` (21): the rules of the 100 test cases. Six of these could not be read before, because of how their
  headings are written.
- `wider` (11): one or more differences. The facts run to 60,000 characters instead of 40,000, a side has up to
  45 arguments instead of 25, Article 10 is heard together with another Article, or the applicant already has a
  case here about a different publication.

Report the result with and without the `wider` cases.

## Why not 45

HUDOC has 287 judgments with no violation of Article 10, and 182 were not already used, mixed or replaced by a
Grand Chamber judgment. 63 of those are only in French. Most of the rest do not set out both sides' submissions
under their own headings, or belong to a dispute we already have.

## Limits

- Only the two judgments from 2026 are likely to be newer than what the models were trained on.
- The Court wrote the facts and submissions after deciding, so this is classifying, not predicting.
- Older cases differ in style from recent ones. `cases.csv` has each judgment's date.
