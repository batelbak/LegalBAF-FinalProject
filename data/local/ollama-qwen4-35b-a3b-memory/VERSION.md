# Does qwen4:35b-a3b remember the 140 cases?

- Model digest 2590105c1e3f, no thinking mode, temperature 0, one call per case, 4 at a time, about 27 minutes on 23 December 2026
- It saw only the facts. Prompt and code: tools/memory_check.py, the prompt from commit 6d82720
- answers.csv holds the checked result per case. The raw answers are only on the PC that ran this: a few of the names it gave belong to model-score cases that people still have to grade
- Results: data/legal-test/RESULTS-memory.md
