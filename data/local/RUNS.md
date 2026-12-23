# Book of runs

Every finished model run, kept unchanged in its own folder here, so that formulas and boosts can be tried later without the server. A rerun gets a new folder. Model versions are the first 12 characters of the digest on the faculty server. "Not recorded" means nobody wrote it down at the time.

What a run contains:

- **Full**: the model linked the real submissions into a graph and judged them.
- **Judge only**: the model judged another run's arguments on that run's links, so only the judge differs.
- **Simulation**: the agents also wrote their own arguments.

## Runs on the 140 cases

These are the runs to fit and test formulas on: 100 test cases (`data/hudoc-sample`) and 40 for training only (`data/hudoc-train`).

| Folder | Model | Version | Kind | Prompts and links | Cases | Date | Duration | Failed |
|---|---|---|---|---|---|---|---|---|
| `ollama-qwen4-35b-a3b-frozen1` | qwen4:35b-a3b | 2590105c1e3f | Full | commit f25c7f2, majority of 3 shuffles | 140 | 22-23 Dec 2026 | 6 h, 4 at a time | 0 |

## Small runs from choosing the prompts and the model

On the 10 `tune` cases of the model score (`data/model-score`). Too few cases to fit anything on, and not part of the accuracy test.

| Folder | Model | Version | Kind | Prompts and links | Cases | Date | Duration | Failed |
|---|---|---|---|---|---|---|---|---|
| `ollama-gpt-oss-20b-v3` | gpt-oss:20b | 17052f91a42e | Full | commit ff2d2bf, one order of the submissions | 10 | 22 Dec 2026 | 2 min | 0 |
| `ollama-qwen4-35b-a3b-v5shuffle1` | qwen4:35b-a3b | 2590105c1e3f | Full | commit dfff115, one order (shuffle 1) | 10 | 22 Dec 2026 | 10 min, 3 at a time | 0 |
| `ollama-qwen4-35b-a3b-v6votes` | qwen4:35b-a3b | 2590105c1e3f | Full | commit f25c7f2, majority of 6 shuffles | 10 | 22 Dec 2026 | 32 min, 4 at a time | 0 |

The other small runs are part of the blind grading. They are added here when it is finished.

## Older runs, with the first prompts

On the 5 sample cases or on one of them, before the legal factors were added. Their arguments have no factor, so they can't be used for boosts.

| Folder | Model | Version | Cases | Saved |
|---|---|---|---|---|
| `claude-opus-5-5` | claude-opus-5-5 | not recorded | 5 | 20 Dec 2026 |
| `ollama-gemma4-31b` | gemma4:31b | not recorded | 5 | 20 Dec 2026 |
| `ollama-gpt-oss-20b` | gpt-oss:20b | not recorded | 5 | 20 Dec 2026 |
| `ollama-dicta-il-dictalm-3.0-24b-thinking` | DictaLM-3.0-24B-Thinking | not recorded | 5 | 20 Dec 2026 |
| `ollama-qwen3-32b` | Qwen3:32b | not recorded | 1 | 20 Dec 2026 |
| `ollama-gemma4-12b` | gemma4:12b, on a PC | not recorded | 1 | 19 Nov 2026 |
