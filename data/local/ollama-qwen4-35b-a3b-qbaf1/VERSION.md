# QBAF linking rules with one root, trial on 12 cases

- Only points/ is copied, from `ollama-qwen4-35b-a3b-rules3test`. Links and scores are new, with the code of commit 9df22d4
- qwen4:35b-a3b, digest 2590105c1e3f, temperature 0, one case at a time, 24 December 2026. The faculty server was slow, and another user's model was loaded when the run started
- For checking the links and the shape of the graphs only. Don't report verdicts or accuracy for these cases
- Stopped on 24 December at 11:43 because the server was too busy: 9 of the 12 cases are finished. 001-104933, 001-127395 and 001-59207 have only points/
- To resume: build commit 9df22d4 and run `RealGraphRun` with the 12 ids again, `LEGALSIM_MODEL=qwen4:35b-a3b LEGALSIM_RUN=qbaf1 LEGALSIM_PARALLEL=1`. Finished cases are read from this folder. If the linking prompt or the graph rules change first, use a new run name instead
