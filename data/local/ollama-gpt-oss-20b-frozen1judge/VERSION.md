# Frozen run 1 with another judge

- Question: does a weaker judge gain more from the learned boosts? Only the judge differs from `ollama-qwen4-35b-a3b-frozen1`
- Same as frozen run 1: the 140 cases, the arguments (the real submissions), the links (structures/ is copied from there; the raw shuffles are in its link-votes/), the judge's prompt, temperature 0, no thinking mode, 4 cases in parallel
- Judge: gpt-oss:20b. It gives the strength, factor, second factor, concession and duplicates. Duplicates are merged in the graph, so graphs/ can differ from frozen run 1 in that too
- Model digest 17052f91a42e, the same before and after
- Finished 2026-12-23 10:15 Israel time: 140 of 140 cases, 0 failed, 942 s with 4 cases in parallel. Checked: all 2173 arguments have a score and a factor, and the links are the same files as in frozen run 1
