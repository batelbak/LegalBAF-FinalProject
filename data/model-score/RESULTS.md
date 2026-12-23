# Model score results, 23 December 2026

Five runs on the 16 cases. Claude graded the arguments blind, from packets without model names; the key was used only afterwards. The gradings are in `gradings/`. Nothing here says how a case ended.

All scores are out of 100. Judge scores need no grading. The `check` cases were not used while the prompts were written.

| Run | Prompts | Model | Prosecutor | Defence | Judge | Model score | Score on 10 tune / 6 check |
|---|---|---|---|---|---|---|---|
| run-00afdced | current | qwen4:35b-a3b | 65 | 67 | 75 | **69** | 72 / 65 |
| run-c0246fda | current | qwen3.8:27b | 64 | 52 | 56 | **57** | 59 / 54 |
| run-db7a3bd3 | current | Qwen3:4b-instruct | 36 | 34 | 24 | **31** | 28 / 38 |
| run-91370b79 | original | gpt-oss:20b | 37 | 35 | 20 | **31** | 33 / 28 |
| run-d135acb2 | current | gpt-oss:20b | 33 | 35 | 23 | **30** | 32 / 28 |

By group of cases, prosecutor / defence / judge:

| Run | Tune | Check |
|---|---|---|
| run-00afdced | 71 / 71 / 74 | 56 / 61 / 78 |
| run-c0246fda | 67 / 54 / 57 | 60 / 49 / 54 |
| run-db7a3bd3 | 37 / 28 / 19 | 36 / 43 / 34 |
| run-91370b79 | 33 / 35 / 31 | 45 / 36 / 2 |
| run-d135acb2 | 33 / 38 / 25 | 34 / 31 / 20 |

| Run | Arguments | Invented a fact | Legally unsound | Repeats an earlier one |
|---|---|---|---|---|
| run-00afdced | 218 | 14 (6%) | 9 | 39 |
| run-c0246fda | 162 | 9 (6%) | 6 | 13 |
| run-db7a3bd3 | 152 | 19 (13%) | 22 | 32 |
| run-91370b79 | 213 | 78 (37%) | 27 | 63 |
| run-d135acb2 | 231 | 53 (23%) | 19 | 68 |

## How large a difference must be

Ranges are 95% and come from drawing the 16 cases again 4,000 times, comparing two runs on the same cases. As a rule of thumb, the two sides' average has to differ by about 5 to 9 points and the judge by about 15 to 25. On the 6 check cases alone, only the very large differences mean anything.

| | The two sides | Judge |
|---|---|---|
| qwen4:35b-a3b minus qwen3.8:27b | +8 (4 to 13) | +19 (4 to 38) |
| qwen4:35b-a3b minus gpt-oss:20b | +32 (24 to 40) | +53 (37 to 66) |
| gpt-oss:20b, current minus original prompts | -2 (-8 to 4) | +3 (-17 to 21) |

- qwen4:35b-a3b is the best in all three roles.
- The new prompts did not raise the score on gpt-oss:20b. It invented facts less often (23% of its arguments instead of 37%), but its score did not change.
- The ranges cover only the luck of the 16 cases. Each version ran once and one grader graded it. Claude also wrote the analyses the runs are compared with, so a model that thinks like Claude may gain from that.

## Checks

- In run-c0246fda, case 12, the arguments P4 to P6 are only "R1", "R2" and "R3". That is the model's own answer: our code never writes such labels and saves the text as it comes. The code should have rejected it, though. The three were graded as unsound; without them the model score would rise by less than 0.1.

## Does thinking make qwen4:35b-a3b a better judge? (23 December)

No. Same 16 cases, links and judge prompt; only the judge ran again.

| Judge | All 16 | 10 tune | 6 check |
|---|---|---|---|
| The scored run, no thinking | 75 | 74 | 78 |
| The same version again, no thinking | 73 | 69 | 79 |
| With thinking | 73 | 70 | 79 |

- Thinking minus the scored run is -2 (95% range -11 to 6), and minus the repeat +1 (-7 to 8). A small gain or loss cannot be ruled out with 16 cases.
- An exact repeat moved the score by 3 points, so smaller differences between single runs mean nothing. Even at temperature 0 the server does not give exactly the same answers.
- Thinking took 76 to 257 s per case, 2 at a time. Nothing failed and no answer was cut off.

**The thinking shows the model trying to remember the real judgment.** In 15 of the 16 cases it tried to work out which real case this was, and in about 13 it stated or guessed how the Court decided. The names were wrong: in 14 of the 16 the right name never comes up, and in the other 2 it is written in the text the model was given. A check on the 140 cases found little sign of memory too (`data/legal-test/RESULTS-memory.md`). In at least one case it then used the remembered outcome when it decided which side's arguments are stronger. The prompt does not forbid that clearly enough. The scores without thinking may be affected in the same way without showing it.

The thinking text is not in the repository, because it would tell graders how cases may have ended.
