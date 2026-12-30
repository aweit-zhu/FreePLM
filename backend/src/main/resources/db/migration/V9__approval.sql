-- ---- 外部程式 ----

-- secret_encrypted 以部署環境的主金鑰加密；outputs 為程式會回傳、可供後續關卡判斷的數值
CREATE TABLE webhook_endpoint (
    id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name             varchar(100) NOT NULL UNIQUE,
    url              varchar(500) NOT NULL,
    secret_encrypted text         NOT NULL,
    timeout_seconds  int          NOT NULL CHECK (timeout_seconds BETWEEN 1 AND 60),
    max_attempts     int          NOT NULL CHECK (max_attempts BETWEEN 1 AND 10),
    outputs          jsonb        NOT NULL DEFAULT '[]',
    active           boolean      NOT NULL DEFAULT true,
    version          int          NOT NULL DEFAULT 1,
    created_at       timestamptz  NOT NULL DEFAULT now(),
    created_by       bigint REFERENCES app_user,
    updated_at       timestamptz  NOT NULL DEFAULT now(),
    updated_by       bigint REFERENCES app_user
);

-- ---- 流程設定 ----

CREATE TABLE approval_template (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    form_type_id bigint      NOT NULL REFERENCES form_type,
    version_no   int         NOT NULL,
    status       varchar(12) NOT NULL CHECK (status IN ('DRAFT', 'ACTIVE', 'RETIRED')),
    published_at timestamptz,
    published_by bigint REFERENCES app_user,
    version      int         NOT NULL DEFAULT 1,
    created_at   timestamptz NOT NULL DEFAULT now(),
    created_by   bigint REFERENCES app_user,
    updated_at   timestamptz NOT NULL DEFAULT now(),
    updated_by   bigint REFERENCES app_user,
    CONSTRAINT uq_approval_template_no UNIQUE (form_type_id, version_no)
);
CREATE UNIQUE INDEX uq_approval_template_active ON approval_template (form_type_id) WHERE status = 'ACTIVE';
CREATE UNIQUE INDEX uq_approval_template_draft ON approval_template (form_type_id) WHERE status = 'DRAFT';

-- step_key 供條件引用先前的程式關卡，調整順序時不變。草稿可以不完整，發布時才檢查
CREATE TABLE approval_template_step (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    template_id  bigint       NOT NULL REFERENCES approval_template,
    step_no      int          NOT NULL,
    step_key     varchar(20)  NOT NULL,
    name         varchar(100) NOT NULL,
    kind         varchar(10)  NOT NULL CHECK (kind IN ('MANUAL', 'PROGRAM')),
    mode         varchar(5) CHECK (mode IN ('ANY', 'ALL')),
    handler_code varchar(50),
    endpoint_id  bigint REFERENCES webhook_endpoint,
    wait_mode    varchar(10) CHECK (wait_mode IN ('IMMEDIATE', 'CALLBACK')),
    due_days     int          NOT NULL CHECK (due_days BETWEEN 1 AND 365),
    condition    jsonb,
    CONSTRAINT uq_approval_template_step_no UNIQUE (template_id, step_no),
    CONSTRAINT uq_approval_template_step_key UNIQUE (template_id, step_key),
    CONSTRAINT ck_approval_template_step_kind CHECK (CASE kind
        WHEN 'MANUAL' THEN mode IS NOT NULL AND handler_code IS NULL AND endpoint_id IS NULL AND wait_mode IS NULL
        ELSE mode IS NULL AND wait_mode IS NOT NULL AND num_nonnulls(handler_code, endpoint_id) <= 1 END)
);

CREATE TABLE approval_step_assignee (
    id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    template_step_id bigint NOT NULL REFERENCES approval_template_step ON DELETE CASCADE,
    team_role_id     bigint REFERENCES team_role,
    user_id          bigint REFERENCES app_user,
    CONSTRAINT ck_approval_step_assignee CHECK (num_nonnulls(team_role_id, user_id) = 1),
    CONSTRAINT uq_approval_step_assignee UNIQUE NULLS NOT DISTINCT (template_step_id, team_role_id, user_id)
);

-- ---- 送簽紀錄 ----

CREATE TABLE approval_instance (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    form_id         bigint      NOT NULL REFERENCES form,
    template_id     bigint      NOT NULL REFERENCES approval_template,
    round_no        int         NOT NULL,
    applicant_id    bigint      NOT NULL REFERENCES app_user,
    status          varchar(12) NOT NULL DEFAULT 'IN_PROGRESS'
        CHECK (status IN ('IN_PROGRESS', 'APPROVED', 'RETURNED', 'REJECTED', 'WITHDRAWN')),
    current_step_no int         NOT NULL DEFAULT 0,
    submitted_at    timestamptz NOT NULL DEFAULT now(),
    finished_at     timestamptz,
    CONSTRAINT uq_approval_instance_round UNIQUE (form_id, round_no)
);
CREATE UNIQUE INDEX uq_approval_instance_open ON approval_instance (form_id) WHERE status = 'IN_PROGRESS';

-- 送簽時由流程複製，之後不受流程修改影響
CREATE TABLE approval_step (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    instance_id  bigint       NOT NULL REFERENCES approval_instance,
    step_no      int          NOT NULL,
    step_key     varchar(20)  NOT NULL,
    name         varchar(100) NOT NULL,
    kind         varchar(10)  NOT NULL,
    mode         varchar(5),
    handler_code varchar(50),
    endpoint_id  bigint REFERENCES webhook_endpoint,
    wait_mode    varchar(10),
    due_days     int          NOT NULL,
    condition    jsonb,
    status       varchar(12)  NOT NULL DEFAULT 'WAITING'
        CHECK (status IN ('WAITING', 'ACTIVE', 'PASSED', 'SKIPPED', 'ERROR', 'STOPPED')),
    note         text,
    started_at   timestamptz,
    finished_at  timestamptz,
    CONSTRAINT uq_approval_step_no UNIQUE (instance_id, step_no)
);

-- WAITING 為尚未輪到，送簽時即固定簽核人
CREATE TABLE approval_task (
    id                 bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    step_id            bigint      NOT NULL REFERENCES approval_step,
    assignee_id        bigint      NOT NULL REFERENCES app_user,
    status             varchar(12) NOT NULL DEFAULT 'WAITING'
        CHECK (status IN ('WAITING', 'PENDING', 'APPROVED', 'RETURNED', 'REJECTED', 'CANCELLED', 'REASSIGNED')),
    acted_by           bigint REFERENCES app_user,
    acted_at           timestamptz,
    comment            text,
    reassigned_from_id bigint REFERENCES approval_task,
    reassign_reason    text,
    created_at         timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_approval_task_step ON approval_task (step_id);
CREATE INDEX ix_approval_task_assignee ON approval_task (assignee_id) WHERE status IN ('WAITING', 'PENDING');
-- 同一關卡每人只有一個任務
CREATE UNIQUE INDEX uq_approval_task_assignee ON approval_task (step_id, assignee_id) WHERE status <> 'REASSIGNED';

-- next_attempt_at 為下次送出的時間；送出期間延後，程式中斷後可由此接續
CREATE TABLE program_call (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    step_id         bigint      NOT NULL REFERENCES approval_step,
    correlation_id  uuid        NOT NULL UNIQUE DEFAULT gen_random_uuid(),
    request         jsonb       NOT NULL,
    status          varchar(12) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'RETRYING', 'WAITING', 'SUCCEEDED', 'FAILED', 'EXPIRED')),
    result          varchar(12) CHECK (result IN ('PASS', 'ADD_APPROVAL', 'RETURN', 'REJECT')),
    message         text,
    output          jsonb,
    attempts        int         NOT NULL DEFAULT 0,
    next_attempt_at timestamptz DEFAULT now(),
    deadline_at     timestamptz,
    responded_at    timestamptz,
    resolved_by     bigint REFERENCES app_user,
    resolve_reason  text,
    last_error      text,
    created_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_program_call_step ON program_call (step_id);
CREATE INDEX ix_program_call_due ON program_call (next_attempt_at) WHERE status IN ('PENDING', 'RETRYING');
CREATE INDEX ix_program_call_deadline ON program_call (deadline_at) WHERE status = 'WAITING';

CREATE TABLE approval_delegation (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    delegator_id bigint      NOT NULL REFERENCES app_user,
    delegate_id  bigint      NOT NULL REFERENCES app_user,
    start_date   date        NOT NULL,
    end_date     date        NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ck_approval_delegation_person CHECK (delegator_id <> delegate_id),
    CONSTRAINT ck_approval_delegation_date CHECK (start_date <= end_date)
);
CREATE INDEX ix_approval_delegation_delegator ON approval_delegation (delegator_id);
CREATE INDEX ix_approval_delegation_delegate ON approval_delegation (delegate_id);

-- ---- 內建單據的預設流程 ----

INSERT INTO approval_template (form_type_id, version_no, status, published_at)
SELECT id, 1, 'ACTIVE', now() FROM form_type WHERE is_builtin;

INSERT INTO approval_template_step (template_id, step_no, step_key, name, kind, mode, due_days)
SELECT a.id, s.step_no, 's' || s.step_no, r.name, 'MANUAL', 'ANY', 3
FROM (VALUES
    ('IC', 1, 'RD_LEAD'), ('IC', 2, 'QA_REP'),
    ('BA', 1, 'RD_LEAD'), ('BA', 2, 'QA_REP'),
    ('DC', 1, 'RD_LEAD'), ('DC', 2, 'DOC_CONTROL_REP'),
    ('ECR', 1, 'RD_LEAD'), ('ECR', 2, 'QA_REP'), ('ECR', 3, 'MANUFACTURING_REP'),
    ('ECN', 1, 'RD_LEAD'), ('ECN', 2, 'QA_REP'), ('ECN', 3, 'DOC_CONTROL_REP'),
    ('PR', 1, 'QA_REP'), ('PR', 2, 'MANUFACTURING_REP'), ('PR', 3, 'RD_LEAD')
) AS s(code, step_no, role)
JOIN (VALUES ('RD_LEAD', '主管審核'), ('QA_REP', '品質確認'), ('DOC_CONTROL_REP', '文件確認'), ('MANUFACTURING_REP', '製造評估'))
    AS r(role, name) ON r.role = s.role
JOIN form_type t ON t.code = s.code JOIN approval_template a ON a.form_type_id = t.id;

INSERT INTO approval_step_assignee (template_step_id, team_role_id)
SELECT s.id, r.id FROM approval_template_step s
JOIN team_role r ON r.code = CASE s.name WHEN '主管審核' THEN 'RD_LEAD' WHEN '品質確認' THEN 'QA_REP'
    WHEN '文件確認' THEN 'DOC_CONTROL_REP' ELSE 'MANUFACTURING_REP' END;
