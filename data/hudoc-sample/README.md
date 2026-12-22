# HUDOC sample: 100 Article 10 judgments

Test cases for the experiments on this branch. They are separate from the seven cases that were already in `data/cases`, which stay the tuning cases.

## What is in it

- 85 judgments that found a violation of Article 10 and 15 that found none.
- `cases.csv`: one row per case, with the Court's real outcome and a link to HUDOC.
- `ids.txt`: the ids alone, without outcomes, in the order to run them. The rarer outcome is spread evenly, so the first 25 or 50 ids keep about the same proportion.
- `population.json`: the counts behind the proportion, and why each skipped judgment was skipped.
- The cases themselves are in `data/cases/<id>.json` and the full judgments in `data/raw/<id>.txt`.

## Where the 85 to 15 split comes from

It is the real split on HUDOC on 22 December 2026, not a design choice. The count covers every judgment listed in English, of any year and any formation (Committee, Chamber or Grand Chamber), that HUDOC marks with one kind of ruling on Article 10: 1,364 violations and 247 non-violations, or 84.7% violations.

Left out of the count:

- 27 judgments that found both a violation and no violation of Article 10.
- 24 Chamber judgments that the Grand Chamber later replaced, because their outcome did not stand.

The share depends on what is counted. Counted before the replaced judgments were taken out, it was 64% for judgments HUDOC tags with keyword 238, which appears to mark protection of reputation, 79% without Committee judgments, 65% before 2000 and 90% since 2020.

## How a case is made

`tools/build_hudoc_sample.py` draws judgments in a random order (fixed seed) and keeps the first usable ones. No language model is involved:

- **Facts** are copied word for word from the judgment's facts section, without the domestic law part.
- **Arguments** are copied word for word from the parties' submissions on Article 10, split into groups of whole sentences.
  Where a judgment has no separate headings for the two sides, each paragraph goes to the party it says is speaking, and a paragraph that names no speaker stays with the previous one. Third parties' comments are left out.
- **Outcome** comes from the operative part and must agree with HUDOC's own metadata.

A judgment is skipped when it has no English text, when its sections are not clearly marked, or when its facts or submissions mention an earlier Strasbourg ruling in the same dispute.

The `outcome` field is in the case file because `LegalCase` needs it. The agents and the judge are given only the facts and the arguments.

## Things to know when reading results

- Always answering "violation" scores 85% here. Report accuracy for each outcome separately, and their average, next to the plain accuracy.
- There are only 15 non-violation cases, so one case moves that side by almost 7 points.
- These facts are the Court's own text. The facts of the seven older cases were condensed by a language model, so results on the two sets are not directly comparable.
- The skipping favours judgments with a full, clearly structured text. Short Committee judgments are under-represented: 2 of 100, against about a quarter of the judgments counted.
- Some cases are well known, so a model may remember how they ended.

## Running them

RealGraphRun takes case ids as arguments. To re-extract these same 100 cases after a change to the rules, run `python tools/refresh_hudoc_cases.py`. Running `python tools/build_hudoc_sample.py` draws again and can choose different cases.

## Correction, 22 December 2026

The first version put some arguments on the wrong side. The Government's arguments were partly listed as the applicant's in `001-127115` (4), `001-112467` (4), `001-111536` (2) and the training case `001-115013` (1), and a third party's 8 were listed as the Government's in `001-59588`. The rule and these five cases were fixed. The choice of cases, the facts and the outcomes did not change.
