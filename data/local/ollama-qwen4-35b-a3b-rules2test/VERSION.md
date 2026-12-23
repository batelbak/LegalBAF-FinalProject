# New graph rules, 12 cases, second try

- The same 12 cases, model and settings as `ollama-qwen4-35b-a3b-rules1test`, with the new answer format and prompt of commit 5cf3470, 23 December 2026
- Step 1, `RealGraphRun --points-only`: the groupings. They passed a check by hand, with 8 of 154 nodes wrong
- Step 2, `RealGraphRun`: links (majority of 3 shuffles) and scores on those points, 4 cases at a time, 0 failed. The results of 5 cases come from `ollama-qwen4-35b-a3b-rules2again`, where these cases had identical points. The other 7 were linked and scored here
- For checking the shape and repeatability of the graphs only. Don't report verdicts or accuracy for these cases
- `python tools/check_points.py data/local/ollama-qwen4-35b-a3b-rules2test`: 152 pieces became 154 points, no sentence placed by rule, 0 errors, no failed case
