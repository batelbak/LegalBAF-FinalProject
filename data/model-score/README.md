# Two separate scores

| | Model score | Accuracy score |
|---|---|---|
| Question | Do the three agents do good legal work? | Does the final verdict match the Court? |
| Used for | Prompts, choosing a model | The graph, its weights and the formula |
| Compared with | People's own analyses of the case | The real judgment |
| Cases | The 16 listed here | The 100 in `data/hudoc-sample` |
| Never sees | The verdict, the V and NV strengths, the real outcome | The arguments, their weights, the model score |
| Metric | F2 for each side, order of arguments for the judge | Balanced accuracy |
| Command | `python tools/model_score.py` | `python tools/accuracy_score.py` |

`python tools/two_scores.py` prints both, one under the other. They are never combined. Because each is calculated from data the other never reads, every pair of values can occur; `tools/test_scores.py` checks all 121 pairs from 0/0 to 100/100 in steps of 10.

## Accuracy score: balanced accuracy

The average of two shares: real violations that were found, and real non-violations that were found.

- **Not plain accuracy.** 85 of the 100 cases are violations, so always answering "violation" gets 85% without any legal reasoning, and an optimiser would move towards that. It gets 50 here. Plain accuracy is printed below the score.
- **Not F1.** With "violation" as the positive class, always answering "violation" gets an F1 of 92. With "no violation" as the positive class, the value depends on the mix of cases, so scores on two sets could not be compared.
- **Not recall of one side.** Always answering "no violation" would get 100.

50 means no skill, not "half right". A tie or a missing verdict is wrong. There are only 15 non-violations, so one of them moves the score by 3.3 points and the printed range is wide. Small differences between two graphs mean little.

## Model score: the average of three agent scores

**Prosecutor and defence: F2.** Two things are measured for each side.

- *Recall*, half from each of these:
  - Which of the points that the analyses consider part of the case did the agent raise? Points count by their importance.
  - How well did the agent carry over the arguments that this side really made in Strasbourg? Each is rated from 0 (missing) to 3 (fully there) and counts by its weight in the analyses.
- *Precision*: how many of its arguments hold up? An argument fails if it invents a fact, is legally unsound or repeats an earlier one. A failed argument does not count as raising a point either. A sound point that people did not list is not punished.

F2 counts recall more than precision. A weak argument can still be corrected, because the judge can give it a low weight, but nobody downstream can add an argument that was never made. Invented facts are also printed separately.

**Judge: order of arguments** (Somers' D). For every two real submissions in a case that people rate differently, does the judge put them in the same order? 100 is the same order throughout; 0 is no relation, a reversed order, or the same number for everything. Only the order counts, because the size of the numbers is the graph's business. Accuracy or F1 do not fit here, since the judge gives a scale and not a yes or no.

The judge is scored on the parties' real submissions, not on what the agents wrote. They are the same for every model, so a new model's judge needs no new human work.

## The cases

16 judgments that are in none of the other sets, drawn by `tools/build_model_score_cases.py`. Annotators must not know how they ended, so the case files have `"outcome": null`, the judgments are not in `data/raw`, and the mix is not stated here. Please do not look the cases up.

- 10 cases are marked `tune`: use them while changing prompts.
- 6 are marked `check`: look at them only when choosing between finished versions. If the tuning score rises and this one does not, the prompts have been fitted to the cases.
- Cases 1 to 5 are the ones to share when somebody has little time.

## Who does what

- **Legal analysis, before any run:** Claude now, law students later. See the next section.
- **Comparing the agents with the real arguments, after a run:** Tamir, on cases 1 to 5. This needs no legal training: how well is each real argument carried over, and does an agent argument state something that is not in the case? Claude does the same for all 16 without seeing Tamir's answers, and `model_score.py compare` shows whether Claude's answers on the other cases can be trusted.
- **Legal grading, after a run:** Claude now, law students later: which issues an argument raises, whether it is sound and whether it repeats another.

## How people analyse a case

1. From the facts alone, rate each issue in `checklist.json` for each side, from 0 (not worth raising) to 3 (essential).
2. Only then read the real submissions and rate the weight of each, from 0 to 3.

Everyone works before seeing any model output or anyone else's analysis. An analysis stays sealed (`model_score.py seal`) while others still have to do the same cases; sealing only prevents seeing it by accident. Analyses are files in `analyses/`, and the scripts read both plain and sealed ones.

Joining the analyses: importance is averaged, a law student (`"role": "law_student"`) counts twice, and an issue is part of the case from an average of 1. Two submissions that people put in opposite orders are left out of the judge's score. `model_score.py agreement` scores each annotator against the others, which shows what a good human gets.

## Scoring a new model

1. Run `RealGraphRun --no-points` (the judge on the real submissions, in the pieces that people rated) and `SimulationRun` (the two sides) on the ids in `cases.json`.
2. `python tools/model_score.py packet data/local/<model> data/model-score/gradings/<run>.json`. The packet holds the arguments under a code name, not the model's name.
3. Graders who do not know the model fill it in. Under `arguments`: the `issues` each one raises (ids from the checklist) and whether it is `grounded` in the case, legally `sound` and `repeats` an earlier one. Under `real`: which arguments a real one is `carried_by` and `how_well`, from 0 to 3. Tamir's part is filled in through a web form (`tools/form`, https://claude.ai/artifact/36FygekRTpMF3xSc7BHsNm): `model_score.py sheets` makes its documents for the collection `sheets`, and `model_score.py from-form` turns the collection `answers` into a grading.
4. `python tools/two_scores.py data/local/<model> --grading tamir.json claude.json`. Where both answered the same question, the first file counts.

The agents write from the facts alone and never see the real arguments, so a low rating there means that the agent did not think of the argument, not that it copied it badly.

Claude's analysis has a limit: Claude recognised 12 of the 16 judgments, so it is not fully blind. Cases and submissions are otherwise as HUDOC gives them, except that two Government paragraphs in case 9 were first extracted as the applicant's and were moved by hand.

The grading is a judgement too. Have a second person grade a few cases before trusting a small difference between models.
