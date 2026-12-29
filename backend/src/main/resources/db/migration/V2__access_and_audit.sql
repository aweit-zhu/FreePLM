CREATE TABLE app_user (
    id                   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    username             varchar(50)  NOT NULL CHECK (username = lower(username)),
    display_name         varchar(100) NOT NULL,
    password_hash        varchar(100) NOT NULL,
    active               boolean      NOT NULL DEFAULT true,
    failed_count         int          NOT NULL DEFAULT 0,
    locked_until         timestamptz,
    must_change_password boolean      NOT NULL DEFAULT true,
    token_version        int          NOT NULL DEFAULT 1,
    created_at           timestamptz  NOT NULL DEFAULT now(),
    created_by           bigint REFERENCES app_user,
    updated_at           timestamptz  NOT NULL DEFAULT now(),
    updated_by           bigint REFERENCES app_user,
    version              int          NOT NULL DEFAULT 1,
    CONSTRAINT uq_app_user_username UNIQUE (username)
);

CREATE TABLE revoked_token (
    token_id   uuid PRIMARY KEY,
    user_id    bigint      NOT NULL REFERENCES app_user,
    expires_at timestamptz NOT NULL
);
CREATE INDEX ix_revoked_token_expires ON revoked_token (expires_at);

CREATE TABLE role (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code       varchar(30) NOT NULL,
    name       varchar(50) NOT NULL,
    is_builtin boolean     NOT NULL DEFAULT false,
    active     boolean     NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by bigint REFERENCES app_user,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by bigint REFERENCES app_user,
    version    int         NOT NULL DEFAULT 1,
    CONSTRAINT uq_role_code UNIQUE (code),
    CONSTRAINT uq_role_name UNIQUE (name),
    CONSTRAINT ck_role_builtin_active CHECK (active OR NOT is_builtin)
);

CREATE TABLE role_permission (
    role_id         bigint      NOT NULL REFERENCES role,
    permission_code varchar(50) NOT NULL,
    PRIMARY KEY (role_id, permission_code)
);

CREATE TABLE user_role (
    user_id bigint NOT NULL REFERENCES app_user,
    role_id bigint NOT NULL REFERENCES role,
    PRIMARY KEY (user_id, role_id)
);
CREATE INDEX ix_user_role_role ON user_role (role_id);

CREATE TABLE audit_log (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    occurred_at   timestamptz  NOT NULL DEFAULT now(),
    actor_id      bigint REFERENCES app_user,
    action        varchar(40)  NOT NULL,
    subject_type  varchar(40)  NOT NULL,
    subject_id    bigint,
    subject_label varchar(200) NOT NULL,
    before_data   jsonb,
    after_data    jsonb,
    reason        varchar(500)
);
CREATE INDEX ix_audit_log_subject ON audit_log (subject_type, subject_id, id DESC);
CREATE INDEX ix_audit_log_actor ON audit_log (actor_id, id DESC);
CREATE INDEX ix_audit_log_time ON audit_log (occurred_at);
-- 稽核紀錄只能新增與查詢
REVOKE UPDATE, DELETE ON audit_log FROM freeplm_app;

INSERT INTO role (code, name, is_builtin) VALUES
    ('ADMIN', '系統管理員', true),
    ('RD_ENGINEER', '研發工程師', true),
    ('RD_MANAGER', '研發主管', true),
    ('QA', '品保', true),
    ('PURCHASING', '採購', true),
    ('MANUFACTURING', '製造', true),
    ('DOC_CONTROL', '文管', true),
    ('VIEWER', '檢視者', true);

INSERT INTO role_permission (role_id, permission_code)
SELECT r.id, p.permission
FROM (VALUES
    ('ADMIN', 'access.manage'), ('ADMIN', 'audit.view'),
    ('ADMIN', 'setting.master_data'), ('ADMIN', 'setting.attribute'), ('ADMIN', 'setting.lifecycle'),
    ('ADMIN', 'setting.form_type'), ('ADMIN', 'setting.workflow'), ('ADMIN', 'setting.program'),
    ('ADMIN', 'setting.storage'),
    ('RD_ENGINEER', 'part.edit'), ('RD_ENGINEER', 'document.edit'),
    ('RD_ENGINEER', 'change.part.create'), ('RD_ENGINEER', 'change.document.create'),
    ('RD_MANAGER', 'product.manage'), ('RD_MANAGER', 'part.change_scope'), ('RD_MANAGER', 'checkout.force_cancel'),
    ('QA', 'manufacturer_part.approve'),
    ('PURCHASING', 'supplier.manage'),
    ('DOC_CONTROL', 'document.edit'), ('DOC_CONTROL', 'change.document.create'),
    ('DOC_CONTROL', 'part.waive_duplicate'), ('DOC_CONTROL', 'ecn.close')
) AS p(role_code, permission)
JOIN role r ON r.code = p.role_code
UNION ALL
SELECT id, 'ecr.create' FROM role WHERE code <> 'VIEWER';
