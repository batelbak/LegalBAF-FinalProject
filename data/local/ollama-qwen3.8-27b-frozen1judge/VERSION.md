# Frozen run 1 with another judge

- Question: does a weaker judge gain more from the learned boosts? Only the judge differs from `ollama-qwen4-35b-a3b-frozen1`
- Same as frozen run 1: the 140 cases, the arguments (the real submissions), the links (structures/ is copied from there; the raw shuffles are in its link-votes/), the judge's prompt, temperature 0, no thinking mode. Cases at a time: 4 for the first 79 cases, then 2, and 1 for cases with 22 or more arguments, because the server cuts requests at 10 minutes
- Judge: qwen3.8:27b. It gives the strength, factor, second factor, concession and duplicates. Duplicates are merged in the graph, so graphs/ can differ from frozen run 1 in that too
- Model digest aaee06c39dcf
- Finished 2026-12-23 15:10 Israel time: 140 of 140 cases, 15701 s of run time. Checked: all 2173 arguments have a score and a factor, and the links are the same files as in frozen run 1
