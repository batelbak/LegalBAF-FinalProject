# New graph rules, step 1, second try: groupings into legal points, 12 cases

- The same 12 cases, model and settings as `ollama-qwen4-35b-a3b-rules1test`, with the new answer format and prompt of commit 5cf3470, 23 December 2026
- `RealGraphRun --points-only`. No links, scores or verdicts yet: the groupings are read by hand first
- `python tools/check_points.py data/local/ollama-qwen4-35b-a3b-rules2test`: 152 pieces became 154 points, no sentence placed by rule, 0 errors, no failed case
