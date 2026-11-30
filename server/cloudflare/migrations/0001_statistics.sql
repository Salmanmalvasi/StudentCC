CREATE TABLE cohorts (
    cohort_key TEXT PRIMARY KEY,
    campus TEXT NOT NULL,
    semester_id TEXT NOT NULL,
    class_id TEXT NOT NULL,
    stage TEXT NOT NULL,
    marks_basis INTEGER NOT NULL,
    course_code TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    CHECK ((stage = 'INTERNAL_60' AND marks_basis = 60) OR (stage = 'FINAL_100' AND marks_basis = 100))
);
CREATE TABLE contributions (
    cohort_key TEXT NOT NULL REFERENCES cohorts(cohort_key),
    participant_hash TEXT NOT NULL,
    withdrawal_hash TEXT NOT NULL,
    total REAL NOT NULL CHECK (total >= 0 AND total <= 100),
    PRIMARY KEY (cohort_key, participant_hash)
);
CREATE INDEX contributions_withdrawal ON contributions(withdrawal_hash);
