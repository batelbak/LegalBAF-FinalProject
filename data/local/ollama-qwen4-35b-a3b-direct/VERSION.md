# Direct verdict without a graph

- qwen4:35b-a3b, digest 2590105c1e3f, no thinking mode, temperature 0, one call per case, one case at a time, 33 minutes on 23 December 2026, 140 of 140, 0 failed
- It saw the facts and both sides' submissions, as in data/cases. Prompt and code: tools/direct_verdict.py, committed in 6d82720 before any answer was compared with an outcome, and not changed since
- An earlier pass at 4 cases at a time was stopped after 24 cases and set aside without looking at its results
- Results: data/legal-test/RESULTS-direct.md
