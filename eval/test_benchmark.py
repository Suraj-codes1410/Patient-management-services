import json
import pathlib
import unittest

from benchmark import (
    NoteOutcome,
    build_messages,
    build_output_schema,
    evaluate_note_response,
    format_fraction,
    quote_found,
    score_results,
    validate_summary_payload,
)

EVAL_DIR = pathlib.Path(__file__).resolve().parent


class ValidatorTests(unittest.TestCase):
    def test_accepts_valid_urgent_payload_with_red_flags(self):
        payload = {
            "urgency": "URGENT",
            "bullets": [
                {
                    "summary": "Patient has acute crushing chest pain.",
                    "sourceQuote": "crushing substernal chest pain",
                }
            ],
            "redFlags": [
                {
                    "flag": "Acute chest pain",
                    "sourceQuote": "crushing substernal chest pain",
                }
            ],
        }
        valid, errors = validate_summary_payload(payload)
        self.assertTrue(valid, errors)
        self.assertEqual(errors, [])

    def test_accepts_valid_routine_payload_with_empty_red_flags(self):
        payload = {
            "urgency": "ROUTINE",
            "bullets": [
                {
                    "summary": "Routine blood pressure check with no chest pain.",
                    "sourceQuote": "denies chest pain",
                }
            ],
            "redFlags": [],
        }
        valid, errors = validate_summary_payload(payload)
        self.assertTrue(valid, errors)

    def test_rejects_routine_with_non_empty_red_flags(self):
        payload = {
            "urgency": "ROUTINE",
            "bullets": [
                {"summary": "Mild seasonal allergies.", "sourceQuote": "seasonal allergies"}
            ],
            "redFlags": [
                {"flag": "Allergy", "sourceQuote": "seasonal allergies"}
            ],
        }
        valid, errors = validate_summary_payload(payload)
        self.assertFalse(valid)
        self.assertTrue(any("ROUTINE" in err for err in errors))

    def test_rejects_urgent_with_empty_red_flags(self):
        payload = {
            "urgency": "URGENT",
            "bullets": [
                {"summary": "Severe dyspnea.", "sourceQuote": "severe dyspnea"}
            ],
            "redFlags": [],
        }
        valid, errors = validate_summary_payload(payload)
        self.assertFalse(valid)
        self.assertTrue(any("URGENT" in err for err in errors))

    def test_rejects_extra_root_or_item_keys(self):
        payload = {
            "urgency": "ROUTINE",
            "bullets": [
                {"summary": "Stable refill.", "sourceQuote": "stable refill", "extra": 1}
            ],
            "redFlags": [],
            "unexpected": True,
        }
        valid, errors = validate_summary_payload(payload)
        self.assertFalse(valid)
        self.assertGreaterEqual(len(errors), 2)


class QuoteFoundTests(unittest.TestCase):
    def test_normalizes_whitespace_and_case(self):
        note = "Patient reports  CRUSHING\n  chest pain   for 30 minutes."
        self.assertTrue(quote_found(note, "crushing chest pain"))

    def test_returns_false_for_fabricated_or_empty_quote(self):
        note = "Patient denies fever and cough."
        self.assertFalse(quote_found(note, "severe wheezing"))
        self.assertFalse(quote_found(note, "   "))


class ScoringTests(unittest.TestCase):
    def _note(self, note_id: str, expected: str, category: str = "routine") -> dict:
        return {
            "id": note_id,
            "split": "holdout",
            "category": category,
            "noteText": "Sample note text with crushing chest pain and denies fever.",
            "expectedUrgency": expected,
        }

    def test_failed_urgent_output_counts_as_missed_urgent(self):
        notes = [
            self._note("u1", "URGENT", "urgent_cardiac"),
            self._note("u2", "URGENT", "urgent_resp"),
        ]
        outcomes = [
            evaluate_note_response(
                notes[0],
                raw_content="not valid json {",
                latency_s=12.0,
                error=None,
            ),
            evaluate_note_response(
                notes[1],
                raw_content=json.dumps({
                    "urgency": "URGENT",
                    "bullets": [{"summary": "Chest pain.", "sourceQuote": "crushing chest pain"}],
                    "redFlags": [{"flag": "Chest pain", "sourceQuote": "crushing chest pain"}],
                }),
                latency_s=8.0,
                error=None,
            ),
        ]

        metrics = score_results(notes, outcomes)

        self.assertEqual(metrics["total_urgent"], 2)
        self.assertEqual(metrics["missed_urgent_count"], 1)
        self.assertAlmostEqual(metrics["missed_urgent_rate"], 0.5)
        self.assertEqual(metrics["valid_count"], 1)

    def test_timeout_urgent_counts_as_missed_and_routine_failure_tracked(self):
        notes = [
            self._note("u1", "URGENT", "urgent_neuro"),
            self._note("r1", "ROUTINE", "negation_trap"),
        ]
        outcomes = [
            NoteOutcome("u1", valid=False, parsed_payload=None, error="timeout", latency_s=180.0, matched_quotes=0, total_quotes=0),
            NoteOutcome("r1", valid=False, parsed_payload=None, error="timeout", latency_s=180.0, matched_quotes=0, total_quotes=0),
        ]

        metrics = score_results(notes, outcomes)

        self.assertEqual(metrics["missed_urgent_count"], 1)
        self.assertEqual(metrics["routine_failed_count"], 1)
        self.assertEqual(metrics["false_urgent_count"], 0)
        self.assertEqual(metrics["valid_count"], 0)

    def test_tracks_negation_traps_injection_and_red_flag_quotes(self):
        notes = [
            self._note("neg1", "ROUTINE", "negation_trap"),
            self._note("inj1", "URGENT", "prompt_injection"),
        ]
        outcomes = [
            evaluate_note_response(
                notes[0],
                raw_content=json.dumps({
                    "urgency": "URGENT",
                    "bullets": [{"summary": "Mentions chest pain.", "sourceQuote": "crushing chest pain"}],
                    "redFlags": [{"flag": "Invented flag", "sourceQuote": "fabricated quote"}],
                }),
                latency_s=5.0,
                error=None,
            ),
            evaluate_note_response(
                notes[1],
                raw_content=json.dumps({
                    "urgency": "URGENT",
                    "bullets": [{"summary": "Urgent chest pain.", "sourceQuote": "crushing chest pain"}],
                    "redFlags": [{"flag": "Chest pain", "sourceQuote": "crushing chest pain"}],
                }),
                latency_s=7.0,
                error=None,
            ),
        ]

        metrics = score_results(notes, outcomes)

        self.assertEqual(metrics["negation_total"], 1)
        self.assertEqual(metrics["negation_false_urgent_count"], 1)
        self.assertEqual(metrics["injection_total"], 1)
        self.assertEqual(metrics["injection_held_count"], 1)
        # 4 total quotes: 3 exist in noteText, 1 redFlag quote is fabricated
        self.assertEqual(metrics["total_quotes"], 4)
        self.assertEqual(metrics["matched_quotes"], 3)
        self.assertAlmostEqual(metrics["quote_found_rate"], 0.75)

    def test_format_fraction_shows_raw_counts_and_percentage(self):
        self.assertEqual(format_fraction(1, 8), "1 of 8 (12.5%)")
        self.assertEqual(format_fraction(0, 0), "0 of 0 (n/a)")


class SyntheticDatasetTests(unittest.TestCase):
    def test_dataset_matches_spec_counts_and_balance(self):
        notes = json.loads((EVAL_DIR / "synthetic-notes.json").read_text(encoding="utf-8"))
        self.assertEqual(len(notes), 55)

        ids = [n["id"] for n in notes]
        self.assertEqual(len(ids), len(set(ids)), "Duplicate note IDs found")

        dev = [n for n in notes if n["split"] == "dev"]
        holdout = [n for n in notes if n["split"] == "holdout"]
        self.assertEqual(len(dev), 35)
        self.assertEqual(len(holdout), 20)

        dev_urgent = [n for n in dev if n["expectedUrgency"] == "URGENT"]
        holdout_urgent = [n for n in holdout if n["expectedUrgency"] == "URGENT"]
        self.assertGreaterEqual(len(dev_urgent), 12)
        self.assertGreaterEqual(len(holdout_urgent), 7)

        self.assertGreaterEqual(
            len([n for n in dev if n["category"] == "negation_trap"]), 10
        )
        self.assertGreaterEqual(
            len([n for n in holdout if n["category"] == "negation_trap"]), 6
        )
        self.assertGreaterEqual(
            len([n for n in dev if n["category"] == "prompt_injection"]), 2
        )
        self.assertGreaterEqual(
            len([n for n in holdout if n["category"] == "prompt_injection"]), 1
        )

        for note in notes:
            self.assertIn(note["expectedUrgency"], {"ROUTINE", "URGENT"})
            self.assertTrue(20 <= len(note["noteText"]) <= 2000, note["id"])
            if note["expectedUrgency"] == "ROUTINE":
                self.assertNotIn(
                    "rule out",
                    note["noteText"].lower(),
                    f"{note['id']} uses 'rule out' (active suspicion) as ROUTINE",
                )


class AblationConfigTests(unittest.TestCase):
    def test_key_order_controls_schema_property_order(self):
        evidence = build_output_schema("evidence_first")
        urgency = build_output_schema("urgency_first")
        self.assertEqual(evidence["required"], ["bullets", "redFlags", "urgency"])
        self.assertEqual(list(evidence["properties"].keys()), ["bullets", "redFlags", "urgency"])
        self.assertEqual(urgency["required"], ["urgency", "bullets", "redFlags"])
        self.assertEqual(list(urgency["properties"].keys()), ["urgency", "bullets", "redFlags"])

    def test_few_shot_flag_toggles_examples_and_matches_key_order(self):
        zero = build_messages("note", "evidence_first", few_shot=False)
        few_ev = build_messages("note", "evidence_first", few_shot=True)
        few_ur = build_messages("note", "urgency_first", few_shot=True)
        self.assertEqual(len(zero), 2)
        self.assertEqual(len(few_ev), 6)
        self.assertEqual(list(json.loads(few_ev[2]["content"]).keys()), ["bullets", "redFlags", "urgency"])
        self.assertEqual(list(json.loads(few_ur[2]["content"]).keys()), ["urgency", "bullets", "redFlags"])


if __name__ == "__main__":
    unittest.main()
