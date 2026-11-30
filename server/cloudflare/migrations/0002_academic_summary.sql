CREATE TABLE academic_summaries (
    participant_hash TEXT PRIMARY KEY,
    withdrawal_hash TEXT NOT NULL,
    cgpa_at_least_nine INTEGER NOT NULL CHECK (cgpa_at_least_nine IN (0, 1)),
    updated_at TEXT NOT NULL
);
CREATE INDEX academic_summaries_withdrawal ON academic_summaries(withdrawal_hash);

CREATE TABLE academic_summary_state (
    singleton INTEGER PRIMARY KEY CHECK (singleton = 1),
    updated_at TEXT NOT NULL
);
INSERT INTO academic_summary_state (singleton, updated_at)
VALUES (1, strftime('%Y-%m-%dT%H:%M:%fZ', 'now'));
