-- ECN 的來源、受影響項目與發行沿用 ecr.ecn_id、release_form 與 form_item

CREATE TABLE ecn_task (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ecn_id       bigint      NOT NULL REFERENCES release_form,
    description  text        NOT NULL,
    assignee_id  bigint      NOT NULL REFERENCES app_user,
    due_date     date        NOT NULL,
    completed_at timestamptz,
    result       text        NOT NULL DEFAULT '',
    created_at   timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ck_ecn_task_result CHECK ((completed_at IS NULL) = (result = ''))
);
CREATE INDEX ix_ecn_task_ecn ON ecn_task (ecn_id);
CREATE INDEX ix_ecn_task_assignee ON ecn_task (assignee_id) WHERE completed_at IS NULL;

UPDATE form_type SET active = true WHERE code = 'ECN';
