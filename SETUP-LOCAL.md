# Running LegalBAF

By default the project uses the **faculty's Ollama server** (`https://132.73.84.84`). It is free, needs no API key and downloads no model. Connect to the **university VPN** first.
The default model is **Gemma 4 31B** (`gemma4:31b`). To run a model on your own PC instead, add `-Local` (see below).

## The short version

1. Connect to the university VPN.
2. Run `run-local.cmd -SkipSimulation` from a terminal in this folder. Double-clicking **`run-local.cmd`** also works, but then it first runs any missing simulations, which can take an hour. The website no longer shows simulations.
3. That's it. The script:
   - checks for **Java 17+**, and if it is missing offers to install it with `winget` (type `yes`, then reopen the window and run it again)
   - checks that the faculty server is reachable and has the model
   - builds the project (the Maven wrapper downloads Maven itself, so nothing else is needed)
   - **judge pass:** the model's judge weighs the real submissions of all 5 cases
   - **simulation:** the model's agents argue all 5 cases for 3 rounds
   - opens the website at http://localhost:8080

Every step saves to `data\local\ollama-gemma4-31b\` and is skipped on the next run, so the second run opens the site almost immediately.

**How long it takes:** on 20 December 2026 the 5 cases took roughly 2 hours with `gemma4:31b` and 8 minutes with `gpt-oss:20b`. The server is shared, so times vary.

## Which model

Verdicts that matched the real judgment, over the 5 sample cases. The simulations were measured on 20 December 2026 with the earlier single-claim graph; they have not been repeated since then, and their old files were removed. The real-submission verdicts were recomputed on the new graph and did not change.

| Model | Real submissions | Simulation |
|---|---|---|
| `gemma4:31b` (default) | 3 of 5 | 3 of 5 |
| `dicta-il/DictaLM-3.0-24B-Thinking` | 2 of 5 | 2 of 5 |
| `gpt-oss:20b` | 2 of 5 | 2 of 5 |
| Claude (stage A, saved) | 5 of 5 | not run |

Five cases and one run each is a small sample, so treat this as a first impression. Pick another model with `-Model`, for example `run-local.cmd -Model gpt-oss:20b`. If the model isn't on the server, the script lists the ones that are.

## Running on your own PC instead

`run-local.cmd -Local` uses Ollama on this PC: it offers to install Ollama if it is missing, starts it and downloads `gemma4:12b` once (about 8 GB). That model fits an 8 GB card like an RTX 4060, with a little spilling into system RAM. Expect very roughly 10-30 minutes per case.

If you start the Java classes yourself rather than through the script, set `OLLAMA_HOST=http://localhost:11434` to use your own PC.

## Seeing the graphs without a model (demo data)

The website has an **engine** selector next to the hearing mode:
- **Model**: the real agents and judge. This needs the faculty server (VPN), a local Ollama, or a Claude key.
- **Demo data (no model)**: placeholder arguments marked `[DEMO]`, with random links and random judge scores. Everything downstream is the real code: the attack/support tree, the DF-QuAD strengths and the verdict rule. Use it to see the visuals and the mechanics. It is **not an analysis**. Demo results are never saved.

When the model isn't running, the page selects Demo automatically and the header says "(not running)". To see only the website, run `run-local.cmd -SkipJudge -SkipSimulation`, or start the server any other way.

## Choosing the semantics

The verdict is computed with **DF-QuAD** by default. To use one of the other two semantics from the paper, set the environment variable `LEGALSIM_SEMANTICS` to `quad` or `euler` before starting. Every verdict also shows the strengths of violation and no violation under all three, so you can see whether a case depends on the choice. See `docs/QBAF-MODEL.md`.

The graph has two roots, "violation" and "no violation". Set `LEGALSIM_ROOTS` to `1` to build it with the single root "violation". With the same links and scores, the verdict and the score from −1 to 1 stay the same.

## Why the judge pass exists

The stage-A scores in `data\assessments\` were made by Claude. Comparing a Gemma-judged simulation against a Claude-judged baseline would compare two judges, not real arguments against simulated ones. So the Ollama model judges the real submissions again, and each model keeps its own folder:

| Folder | Contents |
|---|---|
| `data\cases`, `data\raw` | The cases, shared by all models |
| `data\assessments`, `data\graphs` | Stage A, judged by Claude (unchanged) |
| `data\local\<model>\assessments`, `structures`, `graphs` | The real submissions, linked and judged by that model (a local model, or `claude-opus-5-5` with `LEGALSIM_LLM=claude`) |
| `data\local\<model>\simulations` | Simulations: transcript, events, timeline, comparison, graph |

## Options

```
run-local.cmd -Cases 001-164453            # one case only (good for a first test)
run-local.cmd -Fresh                       # run the simulations again even if saved
run-local.cmd -SkipJudge -SkipSimulation   # just open the website
run-local.cmd -NoServer                    # compute everything, don't start the site
run-local.cmd -Think                       # thinking mode: maybe a better judge, much slower
run-local.cmd -Model gpt-oss:20b           # a different model on the faculty server
run-local.cmd -Local                       # use Ollama on this PC
```

A good first test is `run-local.cmd -Cases 001-164453`, which runs one case end to end.

### Long runs on the faculty server

`RealGraphRun` and `SimulationRun` wait by themselves when the VPN drops and continue when it is back. Cases that are already saved are skipped, so the same command can be run again after a stop. They read these environment variables:

| Variable | Meaning |
|---|---|
| `LEGALSIM_MODEL` | The model. On the 16 model-score cases `qwen4:35b-a3b` was the best judge of the models tried so far, so the 140-case run used it |
| `LEGALSIM_RUN` | A name for the experiment. Results go to `data\local\<model>-<name>` |
| `LEGALSIM_PARALLEL` | How many cases run at the same time (default 1; the 140-case run used 4) |
| `LEGALSIM_LINK_VOTES` | How many random orders of the submissions are linked per case (default 3). A link is kept when most of them agree |

`RealGraphRun` first joins the submissions into legal points. `--points-only` stops after that step, so the points can be read with `python tools/check_points.py data/local/<run> --read`. A run that only judges another run's links must copy its `points` folder together with `structures`. `--no-points` keeps the submissions in the pieces of `data/cases`; the model score needs that. `--data=data/final-test` reads the cases from another folder with the same layout.

A run ends early if the model crashes or answers too slowly again and again. The next run may use that model again.

The server does not swap a loaded model for another one while the first is being kept loaded (30 minutes after its last call), and requests that wait for more than about 10 minutes fail with HTTP 504. Each run releases its model when it ends, so run different models one after the other, not together.

## Trying a bigger model on your own PC

`gemma4:26b` is a mixture-of-experts model with about 26B parameters, but only about 4B are active per token. On the 32 GB PC it should run at a usable speed even though most of it sits in system RAM, and it should be noticeably smarter. Run `run-local.cmd -Local -Model gemma4:26b`. Its results go to their own folder, so you can compare the two models.

Any model from https://ollama.com/library works the same way with `-Local`.

## If it's slow or runs out of memory (with `-Local`)

- Close games and browsers that use the GPU.
- Turn on Ollama's memory savers: set these as user environment variables in Windows, then restart Ollama from the tray icon:
  - `OLLAMA_FLASH_ATTENTION` = `1`
  - `OLLAMA_KV_CACHE_TYPE` = `q8_0`
- Check where the model is loaded with `ollama ps` while it runs. The PROCESSOR column shows the GPU/CPU split.

## Troubleshooting

| Message | What to do |
|---|---|
| `Cannot reach the faculty Ollama server` or `Cannot reach https://132.73.84.84` | Connect to the university VPN |
| `The Ollama server's certificate changed` | The project accepts only the faculty's current certificate, which expires on 12 January 2027. Once the faculty confirms a new one, set `OLLAMA_CERT_SHA256` to its SHA-256 fingerprint |
| `Ollama is not running` | Open the Ollama app from the Start menu, or run `ollama serve` |
| `Model ... is not installed` | `ollama pull gemma4:12b` |
| Ollama says the model needs a newer version | `winget upgrade Ollama.Ollama` |
| `Judge returned no score for ...` | The model skipped an argument 3 times in a row. Run again, or try another model |
| The site says the judge has not assessed a case | Run `run-local.cmd` without `-SkipJudge` |

## Switching back to Claude

Set `LEGALSIM_LLM=claude` and `LEGALSIM_API_KEY=<your key>`. Results then go to the original `data\` folders. All model settings live in `src/main/java/ac/qbaf/legalsim/llm/Llm.java`.

## Getting the code there

These changes are **not on GitHub**. They exist only as uncommitted edits in the laptop's clone. Either:
- commit them to a branch, push it, and clone or pull that branch on the 4060 PC, or
- copy this whole folder (skipping `target\`) with a USB stick or cloud drive.
