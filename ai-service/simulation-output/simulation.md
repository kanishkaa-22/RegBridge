# Learning simulation - RegBridge AI service

**SYNTHETIC SIMULATION - templated text with known answers; not evidence of accuracy on real IRDAI text.**

Pre-registered on 2026-10-17 before these runs: runs 1-3 (notes P.5: the fix A, B, the harder world D1-D4, this report plan) and run 4 (notes P.6: the conflict rule). Nothing was tuned after seeing results; runs 1-3 are re-run by the same script and reproduce the earlier numbers.

Parameters: 6 rounds x 80 reviewer decisions, reviewer noise 0.05, held-out share 0.2 of the 60 requirement families (never suggested to or reviewed by anyone), seed 42, embedder bge-small, top 3 per cell, exploration 0.1 (at least 1, at most 10), promotion: >= 30 decisions with >= 8 of each, AP +0.01, 80% bootstrap wins, Brier and precision guards.

Review orders: uncertainty (closest to p = 0.5 first, the queue's `uncertainty` sort), confidence (highest first), random. Fixed design: reviewers decide the run's audit items first (in practice a queue filter on the audit flag - not in the backend yet).

Worlds: easy = the first learning demo; hard = + word-overlap decoys, vocabulary paraphrases, artifact-type traps, conflict share 0.30.

Held-out columns are measured on requirement families nobody reviewed. precision/recall: the suggestions a reviewer would see (threshold rule) against all correct pairs; conflicts flagged: true conflicts shown with a mismatch flag; conflicts shown: true conflicts among all suggestions shown (any reason); AP, Brier, ECE: every retrieved pair.

## 1. Easy world, first design (before the fix)

| order | promotions | held-out AP round 0 -> 6 | precision 0 -> 6 | recall 0 -> 6 | Brier 0 -> 6 | worst AP of any round | conflicts shown 0 -> 6 (fewest) |
|---|---|---|---|---|---|---|---|
| uncertainty | 1 | 0.980 -> 0.301 | 0.713 -> 0.212 | 1.000 -> 0.421 | 0.010 -> 0.071 | 0.301 | 4/4 -> 1/4 (1/4) |
| confidence | 0 | 0.980 -> 0.980 | 0.713 -> 0.713 | 1.000 -> 1.000 | 0.010 -> 0.010 | 0.980 | 4/4 -> 4/4 (4/4) |
| random | 1 | 0.980 -> 0.975 | 0.713 -> 0.875 | 1.000 -> 0.983 | 0.010 -> 0.003 | 0.975 | 4/4 -> 4/4 (4/4) |

<details><summary>Every round</summary>

| order | round | decisions (+/-) | champion | event | suggested | precision | recall | conflicts flagged | conflicts shown | AP | Brier | ECE |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| uncertainty | 0 | 0 (0/0) | 0+cold.bge-small.f1 | cold start | 80 | 0.713 | 1.000 | 3/4 | 4/4 | 0.980 | 0.010 | 0.024 |
| uncertainty | 1 | 77 (14/63) | 1+lr.bge-small.f1 | promoted 1+lr.bge-small.f1 | 113 | 0.212 | 0.421 | 0/4 | 1/4 | 0.301 | 0.071 | 0.180 |
| uncertainty | 2 | 143 (17/126) | 1+lr.bge-small.f1 | kept (2+lr.bge-small.f1: wins 0.795 of bootstrap resamples) | 113 | 0.212 | 0.421 | 0/4 | 1/4 | 0.301 | 0.071 | 0.180 |
| uncertainty | 3 | 199 (20/179) | 1+lr.bge-small.f1 | kept (3+lr.bge-small.f1: wins 0.705 of bootstrap resamples) | 113 | 0.212 | 0.421 | 0/4 | 1/4 | 0.301 | 0.071 | 0.180 |
| uncertainty | 4 | 246 (23/223) | 1+lr.bge-small.f1 | kept (4+lr.bge-small.f1: average precision 0.3791 -> 0.3817) | 113 | 0.212 | 0.421 | 0/4 | 1/4 | 0.301 | 0.071 | 0.180 |
| uncertainty | 5 | 278 (26/252) | 1+lr.bge-small.f1 | kept (5+lr.bge-small.f1: average precision 0.237 -> 0.2011) | 113 | 0.212 | 0.421 | 0/4 | 1/4 | 0.301 | 0.071 | 0.180 |
| uncertainty | 6 | 313 (28/285) | 1+lr.bge-small.f1 | kept (6+lr.bge-small.f1: average precision 0.2977 -> 0.1755) | 113 | 0.212 | 0.421 | 0/4 | 1/4 | 0.301 | 0.071 | 0.180 |
| confidence | 0 | 0 (0/0) | 0+cold.bge-small.f1 | cold start | 80 | 0.713 | 1.000 | 3/4 | 4/4 | 0.980 | 0.010 | 0.024 |
| confidence | 1 | 80 (78/2) | 0+cold.bge-small.f1 | kept (1+lr.bge-small.f1: not enough all decisions: 80) | 80 | 0.713 | 1.000 | 3/4 | 4/4 | 0.980 | 0.010 | 0.024 |
| confidence | 2 | 160 (149/11) | 0+cold.bge-small.f1 | kept (2+lr.bge-small.f1: average precision 0.9656 -> 0.9294) | 80 | 0.713 | 1.000 | 3/4 | 4/4 | 0.980 | 0.010 | 0.024 |
| confidence | 3 | 240 (173/67) | 0+cold.bge-small.f1 | kept (3+lr.bge-small.f1: wins 0.79 of bootstrap resamples) | 80 | 0.713 | 1.000 | 3/4 | 4/4 | 0.980 | 0.010 | 0.024 |
| confidence | 4 | 302 (180/122) | 0+cold.bge-small.f1 | kept (4+lr.bge-small.f1: average precision 0.9435 -> 0.9491) | 80 | 0.713 | 1.000 | 3/4 | 4/4 | 0.980 | 0.010 | 0.024 |
| confidence | 5 | 303 (180/123) | 0+cold.bge-small.f1 | kept (5+lr.bge-small.f1: average precision 0.9435 -> 0.951) | 80 | 0.713 | 1.000 | 3/4 | 4/4 | 0.980 | 0.010 | 0.024 |
| confidence | 6 | 304 (180/124) | 0+cold.bge-small.f1 | kept (6+lr.bge-small.f1: average precision 0.9435 -> 0.9494) | 80 | 0.713 | 1.000 | 3/4 | 4/4 | 0.980 | 0.010 | 0.024 |
| random | 0 | 0 (0/0) | 0+cold.bge-small.f1 | cold start | 80 | 0.713 | 1.000 | 3/4 | 4/4 | 0.980 | 0.010 | 0.024 |
| random | 1 | 80 (49/31) | 0+cold.bge-small.f1 | kept (1+lr.bge-small.f1: average precision 0.9134 -> 0.9084) | 80 | 0.713 | 1.000 | 3/4 | 4/4 | 0.980 | 0.010 | 0.024 |
| random | 2 | 158 (95/63) | 0+cold.bge-small.f1 | kept (2+lr.bge-small.f1: average precision 0.9306 -> 0.9286) | 80 | 0.713 | 1.000 | 3/4 | 4/4 | 0.980 | 0.010 | 0.024 |
| random | 3 | 237 (140/97) | 0+cold.bge-small.f1 | kept (3+lr.bge-small.f1: average precision 0.9279 -> 0.9304) | 80 | 0.713 | 1.000 | 3/4 | 4/4 | 0.980 | 0.010 | 0.024 |
| random | 4 | 302 (177/125) | 4+lr.bge-small.f1 | promoted 4+lr.bge-small.f1 | 64 | 0.875 | 0.983 | 3/4 | 4/4 | 0.975 | 0.003 | 0.005 |
| random | 5 | 312 (184/128) | 4+lr.bge-small.f1 | kept (5+lr.bge-small.f1: average precision 0.9427 -> 0.9433) | 64 | 0.875 | 0.983 | 3/4 | 4/4 | 0.975 | 0.003 | 0.005 |
| random | 6 | 312 (184/128) | 4+lr.bge-small.f1 | kept (6+lr.bge-small.f1: average precision 0.9427 -> 0.9433) | 64 | 0.875 | 0.983 | 3/4 | 4/4 | 0.975 | 0.003 | 0.005 |

</details>

## 2. Hard world, first design (before the fix)

| order | promotions | held-out AP round 0 -> 6 | precision 0 -> 6 | recall 0 -> 6 | Brier 0 -> 6 | worst AP of any round | conflicts shown 0 -> 6 (fewest) |
|---|---|---|---|---|---|---|---|
| uncertainty | 2 | 0.959 -> 0.724 | 0.622 -> 1.000 | 0.966 -> 0.276 | 0.011 -> 0.016 | 0.019 | 3/3 -> 0/3 (0/3) |
| confidence | 3 | 0.959 -> 0.962 | 0.622 -> 0.864 | 0.966 -> 0.983 | 0.011 -> 0.004 | 0.921 | 3/3 -> 1/3 (1/3) |
| random | 3 | 0.959 -> 0.947 | 0.622 -> 0.855 | 0.966 -> 0.810 | 0.011 -> 0.005 | 0.837 | 3/3 -> 1/3 (1/3) |

<details><summary>Every round</summary>

| order | round | decisions (+/-) | champion | event | suggested | precision | recall | conflicts flagged | conflicts shown | AP | Brier | ECE |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| uncertainty | 0 | 0 (0/0) | 0+cold.bge-small.f1 | cold start | 90 | 0.622 | 0.966 | 2/3 | 3/3 | 0.959 | 0.011 | 0.030 |
| uncertainty | 1 | 80 (16/64) | 1+lr.bge-small.f1 | promoted 1+lr.bge-small.f1 | 247 | 0.020 | 0.086 | 0/3 | 0/3 | 0.019 | 0.169 | 0.320 |
| uncertainty | 2 | 157 (19/138) | 2+lr.bge-small.f1 | promoted 2+lr.bge-small.f1 | 16 | 1.000 | 0.276 | 0/3 | 0/3 | 0.724 | 0.016 | 0.056 |
| uncertainty | 3 | 236 (25/211) | 2+lr.bge-small.f1 | kept (3+lr.bge-small.f1: wins 0.695 of bootstrap resamples) | 16 | 1.000 | 0.276 | 0/3 | 0/3 | 0.724 | 0.016 | 0.056 |
| uncertainty | 4 | 314 (31/283) | 2+lr.bge-small.f1 | kept (4+lr.bge-small.f1: average precision 0.3631 -> 0.3588) | 16 | 1.000 | 0.276 | 0/3 | 0/3 | 0.724 | 0.016 | 0.056 |
| uncertainty | 5 | 389 (34/355) | 2+lr.bge-small.f1 | kept (5+lr.bge-small.f1: average precision 0.2476 -> 0.2571) | 16 | 1.000 | 0.276 | 0/3 | 0/3 | 0.724 | 0.016 | 0.056 |
| uncertainty | 6 | 458 (40/418) | 2+lr.bge-small.f1 | kept (6+lr.bge-small.f1: wins 0.65 of bootstrap resamples) | 16 | 1.000 | 0.276 | 0/3 | 0/3 | 0.724 | 0.016 | 0.056 |
| confidence | 0 | 0 (0/0) | 0+cold.bge-small.f1 | cold start | 90 | 0.622 | 0.966 | 2/3 | 3/3 | 0.959 | 0.011 | 0.030 |
| confidence | 1 | 80 (78/2) | 0+cold.bge-small.f1 | kept (1+lr.bge-small.f1: not enough all decisions: 80) | 90 | 0.622 | 0.966 | 2/3 | 3/3 | 0.959 | 0.011 | 0.030 |
| confidence | 2 | 160 (129/31) | 0+cold.bge-small.f1 | kept (2+lr.bge-small.f1: average precision 0.9465 -> 0.9526) | 90 | 0.622 | 0.966 | 2/3 | 3/3 | 0.959 | 0.011 | 0.030 |
| confidence | 3 | 238 (152/86) | 3+lr.bge-small.f1 | promoted 3+lr.bge-small.f1 | 78 | 0.731 | 0.983 | 2/3 | 3/3 | 0.921 | 0.006 | 0.005 |
| confidence | 4 | 318 (170/148) | 4+lr.bge-small.f1 | promoted 4+lr.bge-small.f1 | 69 | 0.826 | 0.983 | 0/3 | 1/3 | 0.963 | 0.004 | 0.006 |
| confidence | 5 | 395 (181/214) | 5+lr.bge-small.f1 | promoted 5+lr.bge-small.f1 | 66 | 0.864 | 0.983 | 0/3 | 1/3 | 0.962 | 0.004 | 0.006 |
| confidence | 6 | 399 (181/218) | 5+lr.bge-small.f1 | kept (6+lr.bge-small.f1: average precision 0.9254 -> 0.9256) | 66 | 0.864 | 0.983 | 0/3 | 1/3 | 0.962 | 0.004 | 0.006 |
| random | 0 | 0 (0/0) | 0+cold.bge-small.f1 | cold start | 90 | 0.622 | 0.966 | 2/3 | 3/3 | 0.959 | 0.011 | 0.030 |
| random | 1 | 79 (39/40) | 1+lr.bge-small.f1 | promoted 1+lr.bge-small.f1 | 156 | 0.353 | 0.948 | 0/3 | 1/3 | 0.837 | 0.027 | 0.082 |
| random | 2 | 156 (62/94) | 2+lr.bge-small.f1 | promoted 2+lr.bge-small.f1 | 75 | 0.733 | 0.948 | 0/3 | 1/3 | 0.933 | 0.007 | 0.022 |
| random | 3 | 233 (81/152) | 2+lr.bge-small.f1 | kept (3+lr.bge-small.f1: average precision 0.8732 -> 0.8616) | 75 | 0.733 | 0.948 | 0/3 | 1/3 | 0.933 | 0.007 | 0.022 |
| random | 4 | 307 (102/205) | 2+lr.bge-small.f1 | kept (4+lr.bge-small.f1: average precision 0.8755 -> 0.885) | 75 | 0.733 | 0.948 | 0/3 | 1/3 | 0.933 | 0.007 | 0.022 |
| random | 5 | 383 (116/267) | 2+lr.bge-small.f1 | kept (5+lr.bge-small.f1: average precision 0.8774 -> 0.8839) | 75 | 0.733 | 0.948 | 0/3 | 1/3 | 0.933 | 0.007 | 0.022 |
| random | 6 | 462 (133/329) | 6+lr.bge-small.f1 | promoted 6+lr.bge-small.f1 | 55 | 0.855 | 0.810 | 0/3 | 1/3 | 0.947 | 0.005 | 0.017 |

</details>

## 3. Hard world, fixed design (A audit sample + B prior-anchored training)

| order | promotions | held-out AP round 0 -> 6 | precision 0 -> 6 | recall 0 -> 6 | Brier 0 -> 6 | worst AP of any round | conflicts shown 0 -> 6 (fewest) |
|---|---|---|---|---|---|---|---|
| uncertainty | 2 | 0.959 -> 0.968 | 0.622 -> 0.750 | 0.966 -> 0.983 | 0.011 -> 0.004 | 0.956 | 3/3 -> 2/3 (2/3) |
| confidence | 3 | 0.959 -> 0.967 | 0.622 -> 0.871 | 0.966 -> 0.931 | 0.011 -> 0.004 | 0.959 | 3/3 -> 1/3 (1/3) |
| random | 2 | 0.959 -> 0.964 | 0.622 -> 0.909 | 0.966 -> 0.862 | 0.011 -> 0.004 | 0.959 | 3/3 -> 1/3 (1/3) |

<details><summary>Every round</summary>

| order | round | decisions (+/-) | champion | event | suggested | precision | recall | conflicts flagged | conflicts shown | AP | Brier | ECE |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| uncertainty | 0 | 0 (0/0) | 0+cold.bge-small.f1 | cold start | 90 | 0.622 | 0.966 | 2/3 | 3/3 | 0.959 | 0.011 | 0.030 |
| uncertainty | 1 | 80 (37/43) | 1+anchored.bge-small.f1 | promoted 1+anchored.bge-small.f1 | 65 | 0.846 | 0.948 | 2/3 | 3/3 | 0.956 | 0.005 | 0.009 |
| uncertainty | 2 | 159 (58/101) | 1+anchored.bge-small.f1 | kept (2+anchored.bge-small.f1: wins 0.79 of bootstrap resamples) | 65 | 0.846 | 0.948 | 2/3 | 3/3 | 0.956 | 0.005 | 0.009 |
| uncertainty | 3 | 237 (76/161) | 1+anchored.bge-small.f1 | kept (3+anchored.bge-small.f1: precision at threshold 0.8378 -> 0.8095) | 65 | 0.846 | 0.948 | 2/3 | 3/3 | 0.956 | 0.005 | 0.009 |
| uncertainty | 4 | 317 (128/189) | 4+anchored.bge-small.f1 | promoted 4+anchored.bge-small.f1 | 76 | 0.750 | 0.983 | 1/3 | 2/3 | 0.968 | 0.004 | 0.006 |
| uncertainty | 5 | 376 (181/195) | 4+anchored.bge-small.f1 | kept (5+anchored.bge-small.f1: average precision 0.8951 -> 0.8853) | 76 | 0.750 | 0.983 | 1/3 | 2/3 | 0.968 | 0.004 | 0.006 |
| uncertainty | 6 | 377 (181/196) | 4+anchored.bge-small.f1 | kept (6+anchored.bge-small.f1: average precision 0.8987 -> 0.8861) | 76 | 0.750 | 0.983 | 1/3 | 2/3 | 0.968 | 0.004 | 0.006 |
| confidence | 0 | 0 (0/0) | 0+cold.bge-small.f1 | cold start | 90 | 0.622 | 0.966 | 2/3 | 3/3 | 0.959 | 0.011 | 0.030 |
| confidence | 1 | 80 (41/39) | 1+anchored.bge-small.f1 | promoted 1+anchored.bge-small.f1 | 52 | 0.885 | 0.793 | 1/3 | 1/3 | 0.967 | 0.004 | 0.008 |
| confidence | 2 | 160 (112/48) | 1+anchored.bge-small.f1 | kept (2+anchored.bge-small.f1: average precision 0.8892 -> 0.8805) | 52 | 0.885 | 0.793 | 1/3 | 1/3 | 0.967 | 0.004 | 0.008 |
| confidence | 3 | 238 (147/91) | 3+anchored.bge-small.f1 | promoted 3+anchored.bge-small.f1 | 71 | 0.803 | 0.983 | 1/3 | 2/3 | 0.963 | 0.004 | 0.007 |
| confidence | 4 | 318 (168/150) | 3+anchored.bge-small.f1 | kept (4+anchored.bge-small.f1: average precision 0.9031 -> 0.9122) | 71 | 0.803 | 0.983 | 1/3 | 2/3 | 0.963 | 0.004 | 0.007 |
| confidence | 5 | 367 (177/190) | 5+anchored.bge-small.f1 | promoted 5+anchored.bge-small.f1 | 62 | 0.871 | 0.931 | 0/3 | 1/3 | 0.967 | 0.004 | 0.008 |
| confidence | 6 | 368 (177/191) | 5+anchored.bge-small.f1 | kept (6+anchored.bge-small.f1: average precision 0.9105 -> 0.91) | 62 | 0.871 | 0.931 | 0/3 | 1/3 | 0.967 | 0.004 | 0.008 |
| random | 0 | 0 (0/0) | 0+cold.bge-small.f1 | cold start | 90 | 0.622 | 0.966 | 2/3 | 3/3 | 0.959 | 0.011 | 0.030 |
| random | 1 | 79 (35/44) | 1+anchored.bge-small.f1 | promoted 1+anchored.bge-small.f1 | 50 | 0.860 | 0.741 | 0/3 | 1/3 | 0.963 | 0.004 | 0.011 |
| random | 2 | 159 (69/90) | 1+anchored.bge-small.f1 | kept (2+anchored.bge-small.f1: precision at threshold 0.8333 -> 0.8125) | 50 | 0.860 | 0.741 | 0/3 | 1/3 | 0.963 | 0.004 | 0.011 |
| random | 3 | 238 (111/127) | 3+anchored.bge-small.f1 | promoted 3+anchored.bge-small.f1 | 55 | 0.909 | 0.862 | 0/3 | 1/3 | 0.964 | 0.004 | 0.010 |
| random | 4 | 316 (148/168) | 3+anchored.bge-small.f1 | kept (4+anchored.bge-small.f1: average precision 0.8481 -> 0.8411) | 55 | 0.909 | 0.862 | 0/3 | 1/3 | 0.964 | 0.004 | 0.010 |
| random | 5 | 362 (171/191) | 3+anchored.bge-small.f1 | kept (5+anchored.bge-small.f1: average precision 0.8671 -> 0.8579) | 55 | 0.909 | 0.862 | 0/3 | 1/3 | 0.964 | 0.004 | 0.010 |
| random | 6 | 362 (171/191) | 3+anchored.bge-small.f1 | kept (6+anchored.bge-small.f1: average precision 0.8671 -> 0.8579) | 55 | 0.909 | 0.862 | 0/3 | 1/3 | 0.964 | 0.004 | 0.010 |

</details>

## 4. Hard world, fixed design + conflict rule on cold-start relevance

| order | promotions | held-out AP round 0 -> 6 | precision 0 -> 6 | recall 0 -> 6 | Brier 0 -> 6 | worst AP of any round | conflicts shown 0 -> 6 (fewest) |
|---|---|---|---|---|---|---|---|
| uncertainty | 2 | 0.959 -> 0.968 | 0.622 -> 0.750 | 0.966 -> 0.983 | 0.011 -> 0.004 | 0.956 | 3/3 -> 3/3 (3/3) |
| confidence | 3 | 0.959 -> 0.967 | 0.622 -> 0.871 | 0.966 -> 0.931 | 0.011 -> 0.004 | 0.959 | 3/3 -> 3/3 (2/3) |
| random | 2 | 0.959 -> 0.964 | 0.622 -> 0.909 | 0.966 -> 0.862 | 0.011 -> 0.004 | 0.959 | 3/3 -> 3/3 (3/3) |

<details><summary>Every round</summary>

| order | round | decisions (+/-) | champion | event | suggested | precision | recall | conflicts flagged | conflicts shown | AP | Brier | ECE |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| uncertainty | 0 | 0 (0/0) | 0+cold.bge-small.f1 | cold start | 90 | 0.622 | 0.966 | 2/3 | 3/3 | 0.959 | 0.011 | 0.030 |
| uncertainty | 1 | 80 (37/43) | 1+anchored.bge-small.f1 | promoted 1+anchored.bge-small.f1 | 65 | 0.846 | 0.948 | 2/3 | 3/3 | 0.956 | 0.005 | 0.009 |
| uncertainty | 2 | 159 (58/101) | 1+anchored.bge-small.f1 | kept (2+anchored.bge-small.f1: wins 0.79 of bootstrap resamples) | 65 | 0.846 | 0.948 | 2/3 | 3/3 | 0.956 | 0.005 | 0.009 |
| uncertainty | 3 | 237 (76/161) | 1+anchored.bge-small.f1 | kept (3+anchored.bge-small.f1: precision at threshold 0.8378 -> 0.8095) | 65 | 0.846 | 0.948 | 2/3 | 3/3 | 0.956 | 0.005 | 0.009 |
| uncertainty | 4 | 317 (128/189) | 4+anchored.bge-small.f1 | promoted 4+anchored.bge-small.f1 | 76 | 0.750 | 0.983 | 2/3 | 3/3 | 0.968 | 0.004 | 0.006 |
| uncertainty | 5 | 376 (181/195) | 4+anchored.bge-small.f1 | kept (5+anchored.bge-small.f1: average precision 0.8951 -> 0.8853) | 76 | 0.750 | 0.983 | 2/3 | 3/3 | 0.968 | 0.004 | 0.006 |
| uncertainty | 6 | 377 (181/196) | 4+anchored.bge-small.f1 | kept (6+anchored.bge-small.f1: average precision 0.8987 -> 0.8861) | 76 | 0.750 | 0.983 | 2/3 | 3/3 | 0.968 | 0.004 | 0.006 |
| confidence | 0 | 0 (0/0) | 0+cold.bge-small.f1 | cold start | 90 | 0.622 | 0.966 | 2/3 | 3/3 | 0.959 | 0.011 | 0.030 |
| confidence | 1 | 80 (41/39) | 1+anchored.bge-small.f1 | promoted 1+anchored.bge-small.f1 | 52 | 0.885 | 0.793 | 2/3 | 2/3 | 0.967 | 0.004 | 0.008 |
| confidence | 2 | 160 (112/48) | 1+anchored.bge-small.f1 | kept (2+anchored.bge-small.f1: average precision 0.8892 -> 0.8805) | 52 | 0.885 | 0.793 | 2/3 | 2/3 | 0.967 | 0.004 | 0.008 |
| confidence | 3 | 238 (147/91) | 3+anchored.bge-small.f1 | promoted 3+anchored.bge-small.f1 | 71 | 0.803 | 0.983 | 2/3 | 3/3 | 0.963 | 0.004 | 0.007 |
| confidence | 4 | 318 (168/150) | 3+anchored.bge-small.f1 | kept (4+anchored.bge-small.f1: average precision 0.9031 -> 0.9122) | 71 | 0.803 | 0.983 | 2/3 | 3/3 | 0.963 | 0.004 | 0.007 |
| confidence | 5 | 367 (177/190) | 5+anchored.bge-small.f1 | promoted 5+anchored.bge-small.f1 | 62 | 0.871 | 0.931 | 2/3 | 3/3 | 0.967 | 0.004 | 0.008 |
| confidence | 6 | 368 (177/191) | 5+anchored.bge-small.f1 | kept (6+anchored.bge-small.f1: average precision 0.9105 -> 0.91) | 62 | 0.871 | 0.931 | 2/3 | 3/3 | 0.967 | 0.004 | 0.008 |
| random | 0 | 0 (0/0) | 0+cold.bge-small.f1 | cold start | 90 | 0.622 | 0.966 | 2/3 | 3/3 | 0.959 | 0.011 | 0.030 |
| random | 1 | 79 (35/44) | 1+anchored.bge-small.f1 | promoted 1+anchored.bge-small.f1 | 50 | 0.860 | 0.741 | 2/3 | 3/3 | 0.963 | 0.004 | 0.011 |
| random | 2 | 159 (69/90) | 1+anchored.bge-small.f1 | kept (2+anchored.bge-small.f1: precision at threshold 0.8333 -> 0.8125) | 50 | 0.860 | 0.741 | 2/3 | 3/3 | 0.963 | 0.004 | 0.011 |
| random | 3 | 238 (111/127) | 3+anchored.bge-small.f1 | promoted 3+anchored.bge-small.f1 | 55 | 0.909 | 0.862 | 2/3 | 3/3 | 0.964 | 0.004 | 0.010 |
| random | 4 | 316 (148/168) | 3+anchored.bge-small.f1 | kept (4+anchored.bge-small.f1: average precision 0.8481 -> 0.8411) | 55 | 0.909 | 0.862 | 2/3 | 3/3 | 0.964 | 0.004 | 0.010 |
| random | 5 | 362 (171/191) | 3+anchored.bge-small.f1 | kept (5+anchored.bge-small.f1: average precision 0.8671 -> 0.8579) | 55 | 0.909 | 0.862 | 2/3 | 3/3 | 0.964 | 0.004 | 0.010 |
| random | 6 | 362 (171/191) | 3+anchored.bge-small.f1 | kept (6+anchored.bge-small.f1: average precision 0.8671 -> 0.8579) | 55 | 0.909 | 0.862 | 2/3 | 3/3 | 0.964 | 0.004 | 0.010 |

</details>

## 5. Gold evaluation: every model version ranked against the known answers

Added 2026-10-31 (not part of the 2026-10-17 pre-registration). The production design (fixed + conflict rule, uncertainty order) on the gold world: the hard world plus D5, a Customer Information Sheet per product restating 40% of its implemented duties (a second right artifact), and D6, near-copies of right clauses in branch practice notes (a laxer figure: a conflict to reject; or limited to another line: a distractor). Each model version is scored on the held-out families. P@k: correct among a cell's top k candidates / k; R@5: correct among the top 5 / all correct artifacts of the cell. Approved, shown: the suggestions the model would show that a correct reviewer approves, by confidence. Correct above / below threshold: every retrieved candidate, split at the model's own threshold (below = what it hides).

Held out: 12 requirement families nobody reviewed; 58 requirement x product cells with at least one correct artifact (29 with more than one), 87 correct pairs.

| version | status | trained | P@1 | P@3 | R@5 | AP | Brier | threshold | approved, shown, confidence >= 0.8 | approved, shown, < 0.8 | correct above threshold | correct below threshold (missed) |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 0+cold.bge-small.f1 | cold start | - | 1.000 | 0.494 | 1.000 | 0.907 | 0.017 | 0.500 | 91.0% (61 of 67) | 27.9% (17 of 61) | 61.9% (78 of 126) | 0.4% (9 of 2400) |
| 1+anchored.bge-small.f1 | retired | round 1 | 1.000 | 0.500 | 1.000 | 0.928 | 0.008 | 0.485 | 96.2% (50 of 52) | 62.8% (27 of 43) | 84.6% (77 of 91) | 0.4% (10 of 2435) |
| 2+anchored.bge-small.f1 | champion | round 2 | 1.000 | 0.500 | 1.000 | 0.937 | 0.007 | 0.394 | 100.0% (52 of 52) | 54.5% (24 of 44) | 82.6% (76 of 92) | 0.5% (11 of 2434) |
| 3+anchored.bge-small.f1 | rejected | round 3 | 1.000 | 0.500 | 1.000 | 0.939 | 0.008 | 0.475 | 100.0% (51 of 51) | 64.3% (18 of 28) | 92.0% (69 of 75) | 0.7% (18 of 2451) |
| 4+anchored.bge-small.f1 | rejected | round 4 | 1.000 | 0.500 | 1.000 | 0.935 | 0.008 | 0.437 | 100.0% (50 of 50) | 65.0% (26 of 40) | 88.4% (76 of 86) | 0.5% (11 of 2440) |
| 5+anchored.bge-small.f1 | rejected | round 5 | 1.000 | 0.500 | 1.000 | 0.926 | 0.008 | 0.407 | 100.0% (45 of 45) | 60.0% (24 of 40) | 85.2% (69 of 81) | 0.7% (18 of 2445) |
| 6+anchored.bge-small.f1 | rejected | round 6 | 1.000 | 0.500 | 1.000 | 0.932 | 0.008 | 0.377 | 100.0% (44 of 44) | 60.4% (32 of 53) | 81.7% (76 of 93) | 0.5% (11 of 2433) |

Champion against challengers (each promotion decision, judged on the decided audit sample, out-of-fold):

| version | status | trained | decisions | AP | Brier | precision at threshold | decision |
|---|---|---|---|---|---|---|---|
| 1+anchored.bge-small.f1 | retired | round 1 | 80 | 0.8812 | 0.1425 | 0.8056 | promoted |
| 2+anchored.bge-small.f1 | champion | round 2 | 160 | 0.9135 | 0.134 | 0.8 | promoted |
| 3+anchored.bge-small.f1 | rejected | round 3 | 239 | 0.9069 | 0.1407 | 0.8077 | kept the champion: average precision 0.9137 -> 0.9069 (gain -0.0068, need +0.01); wins 0.25 of bootstrap resamples (need 0.8) |
| 4+anchored.bge-small.f1 | rejected | round 4 | 317 | 0.9141 | 0.1346 | 0.8269 | kept the champion: average precision 0.9231 -> 0.9141 (gain -0.0090, need +0.01); wins 0.17 of bootstrap resamples (need 0.8) |
| 5+anchored.bge-small.f1 | rejected | round 5 | 397 | 0.92 | 0.1284 | 0.8 | kept the champion: average precision 0.9177 -> 0.92 (gain +0.0023, need +0.01); wins 0.75 of bootstrap resamples (need 0.8); precision at threshold 0.8302 -> 0.8 (may drop by at most 0.02) |
| 6+anchored.bge-small.f1 | rejected | round 6 | 477 | 0.9143 | 0.1338 | 0.8 | kept the champion: average precision 0.9094 -> 0.9143 (gain +0.0049, need +0.01); precision at threshold 0.8269 -> 0.8 (may drop by at most 0.02) |

_Generated by `ai-service/scripts/learning_report.py` in 511 s._
