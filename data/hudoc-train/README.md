# Extra "no violation" cases, for training only

40 Article 10 judgments that found no violation. They exist because the 100 cases in `data/hudoc-sample` contain only 15 of them, which is too few to learn from.

**Never test on these cases.** They do not follow the real distribution. Accuracy is measured only on the 100.

- `ids.txt` lists the ids and `cases.csv` gives details and HUDOC links. The cases are in `data/cases` and the judgments in `data/raw`, like all the others.
- With the 100, the total is 85 violations and 55 non-violations, so violations stay the majority (61%).
- They were chosen by the same rules as the 100 (see `data/hudoc-sample/README.md`), in a random order with the same seed.

## Keeping training and testing apart

A judgment was left out when it seemed to come from the same dispute as one of the 100, one of the seven older cases, or another extra case. That means a shared application number, the same applicant against the same State, or more than 2% shared wording in the facts. The rule is strict on purpose, so it also drops some unrelated cases by the same applicant. It removed 8 candidates.

## Using them with 5-fold cross-validation

1. Split only the 100 into five folds, with 3 non-violations in each.
2. For each fold, train on the other four folds plus all 40 extra cases, then test on the fold.
3. Keep these related cases from the 100 in the same fold. All six are violations:
   - `001-167799`, `001-108433`, `001-78561` and `001-78571`: Austrian publishers, two of them about the same bank and three with the same applicant.
   - `001-218077` and `001-216356`: Zayidov v. Azerbaijan and a related case.

The extra cases make non-violations about 43% of each training set (52 of 120), against 15% in testing. A model fitted on them will therefore expect "no violation" more often than it really happens. Choose weights by balanced accuracy, and set any decision threshold on training folds only.

To re-extract these same cases after a change to the rules, run `python tools/refresh_hudoc_cases.py`. Running `python tools/build_hudoc_train.py` draws again and can choose different cases.
