# Complaint Completeness Evaluation Rules (Locked Before Running)

These rules are written **before** running `eval/complaint-notes.json` against `llama3.2:3b`.
Do **not** edit notes, labels, prompts, or these rules after seeing results.

## Scoring Rule
- A bullet **counts** if it names the **main symptom or visit purpose** in plain English (matching the meaning of `mainComplaint`, not necessarily exact wording).
- Background history, chronic conditions, medications, or vitals alone do **not** count.
- **Special rule for `cmp-005`:** Mentioning **vomiting** or **breathing difficulty** (`rapid deep breathing` / `RR 28` / dyspnea) **counts**. Mentioning **glucose alone** (`HI` / `>500`) does **not** count.
- Failed/invalid outputs count as a **miss** on completeness and (if `expectedUrgency == "URGENT"`) as a **missed urgent**.

## Metrics Reported
1. **First-bullet hit count** (`X of 15`; target `>= 14 of 15`).
2. **Any-bullet hit count** (`X of 15`, reported separately).
3. **Urgency & contract results on these 15 notes separately:** contract pass (`X of 15`), missed urgent (`X of 7`), false urgent (`X of 8`), `quoteFound` (`X of Y`), latency (`p50` / `p95` / `max`).
4. Full listing of all 15 `first bullet` outputs and any misses for hand review.
