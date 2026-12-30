-- ---- 單據類型的外部呼叫 ----

ALTER TABLE form_action DROP CONSTRAINT form_action_kind_check;
ALTER TABLE form_action ALTER COLUMN handler_code DROP NOT NULL;
ALTER TABLE form_action ADD COLUMN endpoint_id bigint REFERENCES webhook_endpoint;
ALTER TABLE form_action ADD CONSTRAINT ck_form_action_kind CHECK (
    kind = 'BUILTIN' AND handler_code IS NOT NULL AND endpoint_id IS NULL
    OR kind = 'EXTERNAL' AND handler_code IS NULL AND endpoint_id IS NOT NULL);
CREATE INDEX ix_form_action_endpoint ON form_action (endpoint_id) WHERE endpoint_id IS NOT NULL;

-- 與單據的狀態變更在同一交易寫入，提交後由背景工作送出
CREATE TABLE webhook_delivery (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- 重試與重送時不變，讓對方能避免重複處理
    event_id        uuid        NOT NULL UNIQUE,
    form_id         bigint      NOT NULL REFERENCES form,
    endpoint_id     bigint      NOT NULL REFERENCES webhook_endpoint,
    event           varchar(20) NOT NULL CHECK (event IN ('SUBMIT', 'APPROVE', 'RETURN', 'REJECT', 'CLOSE')),
    payload         jsonb       NOT NULL,
    status          varchar(12) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'RETRYING', 'SUCCEEDED', 'FAILED')),
    attempts        int         NOT NULL DEFAULT 0,
    next_attempt_at timestamptz DEFAULT now(),
    response_code   int,
    last_error      text,
    created_at      timestamptz NOT NULL DEFAULT now(),
    finished_at     timestamptz
);
CREATE INDEX ix_webhook_delivery_form ON webhook_delivery (form_id);
CREATE INDEX ix_webhook_delivery_endpoint ON webhook_delivery (endpoint_id);
CREATE INDEX ix_webhook_delivery_due ON webhook_delivery (next_attempt_at) WHERE status IN ('PENDING', 'RETRYING');

-- ---- 生命週期與團隊角色 ----

CREATE UNIQUE INDEX uq_lifecycle_template_draft ON lifecycle_template (subject) WHERE status = 'DRAFT';

-- 系統提供的角色不能刪除
ALTER TABLE team_role ADD COLUMN is_builtin boolean NOT NULL DEFAULT false;
UPDATE team_role SET is_builtin = true;
