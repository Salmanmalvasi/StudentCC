ALTER TABLE academic_summaries
ADD COLUMN share_class_tally INTEGER NOT NULL DEFAULT 0 CHECK (share_class_tally IN (0, 1));

ALTER TABLE contributions
ADD COLUMN academic_participant_hash TEXT;

CREATE INDEX contributions_academic_participant
ON contributions(academic_participant_hash, cohort_key);
