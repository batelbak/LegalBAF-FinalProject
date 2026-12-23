# Does the graph beat just asking the model?

23 December 2026. qwen4:35b-a3b read the facts and both sides' submissions of each case and gave the verdict itself, in one call, with no graph. Compared with frozen run 1, where the same model links and scores the arguments and the formula decides. Reproduce with `python tools/direct_verdict.py report data/local/ollama-qwen4-35b-a3b-direct data/local/ollama-qwen4-35b-a3b-frozen1/graphs`.

**No sign that the graph makes the verdicts more accurate.** Asking directly scored higher, but the difference is within chance.

| | Direct verdict | Graph, current formula |
|---|---|---|
| **Balanced accuracy, 100 test cases** | 78 (66 to 89) | 72 (59 to 84) |
| Violations found | 76% | 71% |
| Non-violations found | 80% | 73% |
| Plain accuracy | 77% | 71% |
| **Balanced accuracy, all 140** | 74 (66 to 81) | 71 (63 to 79) |

- Direct minus graph, same cases: +6.3 (-8.6 to +21.8) on the 100, and +2.9 (-6.0 to +12.2) on the 140. On the 100, 15 cases are right only directly and 9 only with the graph.
- Always answering "violation" gives 85% plain accuracy on the 100, more than either.
- The direct prompt was written once, before any result, and not tuned. The graph's prompts were developed over several versions on other cases, and its formula was not fitted here.
- From the facts alone, without the submissions, the model scored 58 (`RESULTS-memory.md`). That was a different prompt, so the gap is only a hint that the submissions matter.

## What this means

Accuracy is not, so far, a reason to use the graph. What it does offer is an explanation: which arguments decided the case, and what changes when one is removed. A comparison of formulas or boosts should include this baseline, and so should the final test.

The 100 test cases have only 15 non-violations, so differences under about 15 points cannot be settled on them.
