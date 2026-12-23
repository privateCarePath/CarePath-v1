-- CarePath v1 phase A6: the administrator's list of patients' reports, newest first.
--
-- Most reviews are confirmations, so this index holds the reports only. It gives each page in
-- order from the row the page before ended on.

CREATE INDEX ix_visit_review_disputed ON visit_review (facility_id, created_at DESC, id DESC)
    WHERE state = 'DISPUTED';
