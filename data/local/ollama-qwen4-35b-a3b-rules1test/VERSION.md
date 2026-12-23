# New graph rules, step 1: groupings into legal points, 12 cases

- qwen4:35b-a3b, digest 2590105c1e3f, no thinking mode, temperature 0, code of commit cdcf5eb, 4 cases at a time, 23 December 2026
- `RealGraphRun --points-only`. No links, scores or verdicts yet: the groupings are read by hand first
- `python tools/check_points.py data/local/ollama-qwen4-35b-a3b-rules1test`: 152 pieces became 74 points, 16 sentences placed by rule, 0 errors
