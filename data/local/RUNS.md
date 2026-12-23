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
| `ollama-gpt-oss-20b-frozen1judge` | gpt-oss:20b | 17052f91a42e | Judge only, on `ollama-qwen4-35b-a3b-frozen1` | commit f25c7f2, links copied | 140 | 23 Dec 2026 | 16 min, 4 at a time | 0 |
| `ollama-qwen3-4b-instruct-frozen1judge` | Qwen3:4b-instruct | 0edcdef34593 | Judge only, on `ollama-qwen4-35b-a3b-frozen1` | commit f25c7f2, links copied | 140 | 23 Dec 2026 | 14 min, 4 at a time | 0 |
| `ollama-mistral-latest-frozen1judge` | mistral:latest | 6577803aa9a0 | Judge only, on `ollama-qwen4-35b-a3b-frozen1` | commit f25c7f2, links copied | 140 | 23 Dec 2026 | 18 min, 4 at a time | 0 |
| `ollama-qwen3.8-27b-frozen1judge` | qwen3.8:27b | aaee06c39dcf | Judge only, on `ollama-qwen4-35b-a3b-frozen1` | commit f25c7f2, links copied | 140 | 23 Dec 2026 | 262 min, 4 at a time, then 2 or 1 | 0 |

## Checks on the 140 cases, without a graph

| Folder | Model | Version | What it answers | Date | Duration | Failed |
|---|---|---|---|---|---|---|
| `ollama-qwen4-35b-a3b-memory` | qwen4:35b-a3b | 2590105c1e3f | Which case is this, and how did it end? Facts only | 23 Dec 2026 | 27 min, 4 at a time | 0 |
| `ollama-qwen4-35b-a3b-direct` | qwen4:35b-a3b | 2590105c1e3f | The verdict itself, from the facts and both sides' submissions | 23 Dec 2026 | 33 min, 1 at a time | 0 |

## Small runs from choosing the prompts and the model

On the 10 `tune` cases of the model score (`data/model-score`). Too few cases to fit anything on, and not part of the accuracy test.

| Folder | Model | Version | Kind | Prompts and links | Cases | Date | Duration | Failed |
|---|---|---|---|---|---|---|---|---|
| `ollama-gpt-oss-20b-v3` | gpt-oss:20b | 17052f91a42e | Full | commit ff2d2bf, one order of the submissions | 10 | 22 Dec 2026 | 2 min | 0 |
| `ollama-qwen4-35b-a3b-v5shuffle1` | qwen4:35b-a3b | 2590105c1e3f | Full | commit dfff115, one order (shuffle 1) | 10 | 22 Dec 2026 | 10 min, 3 at a time | 0 |
| `ollama-qwen4-35b-a3b-v6votes` | qwen4:35b-a3b | 2590105c1e3f | Full | commit f25c7f2, majority of 6 shuffles | 10 | 22 Dec 2026 | 32 min, 4 at a time | 0 |

On all 16 cases of the model score, with simulations. These are the runs that were graded blind; the scores are in `data/model-score/RESULTS.md`.

| Folder | Packet | Model | Version | Prompts and links | Date | Duration (judge + simulations) | Failed |
|---|---|---|---|---|---|---|---|
| `ollama-qwen4-35b-a3b-v4` | run-00afdced | qwen4:35b-a3b | 2590105c1e3f | commit 50b6269, one order | 22-23 Dec 2026 | 16 + 38 min, 3 at a time | 0 |
| `ollama-qwen3.8-27b-v4` | run-c0246fda | qwen3.8:27b | aaee06c39dcf | commit 50b6269, one order | 23 Dec 2026 | 47 + 76 min, 3 at a time | 0 |
| `ollama-qwen3-4b-instruct-v4` | run-db7a3bd3 | Qwen3:4b-instruct | 0edcdef34593 | commit 50b6269, one order | 23 Dec 2026 | 6 + 6 min, 3 at a time | 0 |
| `ollama-gpt-oss-20b-v4` | run-d135acb2 | gpt-oss:20b | 17052f91a42e | commit 50b6269, one order | 22 Dec 2026 | 3 + 10 min, 3 at a time | 0 |
| `ollama-gpt-oss-20b-original` | run-91370b79 | gpt-oss:20b | 17052f91a42e | commit 010d86d (before the changes) | 22-23 Dec 2026 | not recorded | 0 after reruns |
| `ollama-gpt-oss-20b-v2` | none | gpt-oss:20b | 17052f91a42e | commit 3a9f700, 9 simulations only | 22 Dec 2026 | not recorded | 0 |
| `ollama-qwen4-35b-a3b-v4think` | none | qwen4:35b-a3b, thinking on | 2590105c1e3f | judge only, on `ollama-qwen4-35b-a3b-v4` | 23 Dec 2026 | 22 min, 2 at a time (the 3 longest cases 1 at a time) | 0 |
| `ollama-qwen4-35b-a3b-v4again` | none | qwen4:35b-a3b | 2590105c1e3f | judge only, on `ollama-qwen4-35b-a3b-v4`, an exact repeat | 23 Dec 2026 | 9 min, 2 at a time | 0 |

In `ollama-gpt-oss-20b-original`, some check cases first failed because the server was busy, and were run again with one fixed context size. The prompts were the same.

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
