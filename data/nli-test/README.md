# Can a small non-LLM model help the judge?

An entailment (NLI) model reads two texts and returns three numbers: contradiction, neutral, entailment. Two official models were tested offline on 2026-12-22, `roberta-large-mnli` and `bart-large-mnli`. Each scored 3,000 text pairs in 20 to 25 minutes on two CPU cores.

**Result: do not feed the scores into the judge's weights.** The models check short factual statements well, but not whole arguments.

| Question | roberta | bart | Compare with |
|---|---|---|---|
| Short true statement against one that contradicts the facts (AUC of entailment) | 0.92 | 0.94 | word overlap 0.68 |
| Short true statement against an invented one (AUC of entailment) | 0.99 | 0.99 | word overlap 0.82 |
| True short statements wrongly labelled as contradicting the facts | 6/40 | 9/40 | |
| Whole agent argument against the same one with a planted wrong fact (AUC of contradiction) | 0.59 | 0.53 | guessing 0.50 |
| Agent arguments without a planted error, still flagged | 16/18 | 17/18 | |
| Real submissions flagged as conflicting with the facts | 42/92 | 49/92 | |
| Finds which argument an attack answers | 10/30 | 6/30 | word overlap 8/30, random 3/30 |
| Saved verdicts right after lowering scores by contradiction | 8/19 | 9/19 | as saved 11/19, always "violation" 12/19 |
| Saved verdicts right after multiplying scores by entailment | 12/19 | 9/19 | the same |

A possible use: have an agent list the facts it relies on as short statements, and check only those. That has not been tested with statements written by the agents.

## Limits

- Claude wrote the 40 statement triples and chose the 18 planted errors, before running any model. Statements written by the agents may be harder.
- The links are compared with those Claude Opus made in 3 cases, not with a lawyer's.
- The 19 verdicts are different models' runs of the same 5 cases, so differences of a few verdicts mean nothing.
- Both models are from 2019-2020 and were trained on short everyday sentences. A newer one may do better.
- No setting was tuned, and neither the 100 test cases nor the 16 model-score cases were used.

## Running it

`python tools/nli_test.py report data/nli-test/roberta-large-mnli.json` prints everything from the saved scores. To score another model that uses RoBERTa's tokenizer and the same label order, install `torch` and `transformers` and run `python tools/nli_test.py score <model folder> data/nli-test/<name>.json`. The two models came from `https://s3.amazonaws.com/models.huggingface.co/bert/`.
