# Frozen run 1

- Started 2026-12-22 (Israel time), cases: data/hudoc-sample/ids.txt (100), then data/hudoc-train/ids.txt (40)
- Model for linking and judging: qwen4:35b-a3b, digest 2590105c1e3f, temperature 0, no thinking mode
- Code: commit f25c7f2 (prompts and linking); command RealGraphRun
- Links: 3 shuffles per case, kept when at least 2 agree. All raw links are in link-votes/
- assessments/, structures/ and graphs/ as described in data/legal-test/README.md
- Finished 2026-12-23 05:53 Israel time: 140 of 140 cases, 0 failed, one uninterrupted process (a VPN reload at 00:01 delayed four requests, which were sent again). 21569 s with 4 cases in parallel, 1036 calls. The model digest was the same at the end
- Checked: every submission of every case (2173 in all) has an assessment with a factor, a link entry and 3 raw link shuffles
