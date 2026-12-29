CREATE TABLE lifecycle_template (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    subject    varchar(10)  NOT NULL CHECK (subject IN ('PRODUCT', 'PROJECT')),
    name       varchar(100) NOT NULL,
    version_no int          NOT NULL,
    status     varchar(12)  NOT NULL CHECK (status IN ('DRAFT', 'ACTIVE', 'RETIRED')),
    created_at timestamptz  NOT NULL DEFAULT now(),
    created_by bigint REFERENCES app_user,
    updated_at timestamptz  NOT NULL DEFAULT now(),
    updated_by bigint REFERENCES app_user,
    version    int          NOT NULL DEFAULT 1,
    CONSTRAINT uq_lifecycle_template_version UNIQUE (subject, version_no)
);
-- 新建立的產品與專案套用唯一的使用中設定
CREATE UNIQUE INDEX uq_lifecycle_template_active ON lifecycle_template (subject) WHERE status = 'ACTIVE';

CREATE TABLE lifecycle_phase (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    template_id bigint      NOT NULL REFERENCES lifecycle_template,
    code        varchar(20) NOT NULL,
    label       varchar(50) NOT NULL,
    category    varchar(20) NOT NULL CHECK (category IN
        ('PLANNING', 'DEVELOPMENT', 'PILOT', 'PRODUCTION', 'DISCONTINUED', 'CLOSED')),
    requires_ec boolean     NOT NULL DEFAULT false,
    sort_order  int         NOT NULL,
    CONSTRAINT uq_lifecycle_phase_code UNIQUE (template_id, code),
    CONSTRAINT uq_lifecycle_phase_order UNIQUE (template_id, sort_order)
);

CREATE TABLE product (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code        varchar(40)  NOT NULL CHECK (code = upper(code)),
    name        varchar(200) NOT NULL,
    phase_id    bigint       NOT NULL REFERENCES lifecycle_phase,
    description text         NOT NULL DEFAULT '',
    created_at  timestamptz  NOT NULL DEFAULT now(),
    created_by  bigint REFERENCES app_user,
    updated_at  timestamptz  NOT NULL DEFAULT now(),
    updated_by  bigint REFERENCES app_user,
    version     int          NOT NULL DEFAULT 1,
    CONSTRAINT uq_product_code UNIQUE (code)
);

CREATE TABLE project (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code       varchar(40)  NOT NULL CHECK (code = upper(code)),
    name       varchar(200) NOT NULL,
    phase_id   bigint       NOT NULL REFERENCES lifecycle_phase,
    run_state  varchar(12)  NOT NULL DEFAULT 'ACTIVE' CHECK (run_state IN ('ACTIVE', 'PAUSED', 'CANCELLED', 'CLOSED')),
    start_date date         NOT NULL,
    end_date   date         NOT NULL,
    created_at timestamptz  NOT NULL DEFAULT now(),
    created_by bigint REFERENCES app_user,
    updated_at timestamptz  NOT NULL DEFAULT now(),
    updated_by bigint REFERENCES app_user,
    version    int          NOT NULL DEFAULT 1,
    CONSTRAINT uq_project_code UNIQUE (code),
    CONSTRAINT ck_project_dates CHECK (start_date <= end_date)
);

CREATE TABLE project_product (
    project_id bigint NOT NULL REFERENCES project,
    product_id bigint NOT NULL REFERENCES product,
    PRIMARY KEY (project_id, product_id)
);
CREATE INDEX ix_project_product_product ON project_product (product_id);

-- 依據的階段審查單（form_id）於建立單據資料表時加入；初始階段沒有審查單
CREATE TABLE phase_history (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    product_id bigint REFERENCES product,
    project_id bigint REFERENCES project,
    phase_id   bigint      NOT NULL REFERENCES lifecycle_phase,
    entered_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ck_phase_history_subject CHECK (num_nonnulls(product_id, project_id) = 1)
);
CREATE INDEX ix_phase_history_product ON phase_history (product_id);
CREATE INDEX ix_phase_history_project ON phase_history (project_id);

CREATE TABLE team_role (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code       varchar(30) NOT NULL,
    label      varchar(50) NOT NULL,
    can_edit   boolean     NOT NULL DEFAULT false,
    can_manage boolean     NOT NULL DEFAULT false,
    active     boolean     NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by bigint REFERENCES app_user,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by bigint REFERENCES app_user,
    version    int         NOT NULL DEFAULT 1,
    CONSTRAINT uq_team_role_code UNIQUE (code),
    CONSTRAINT uq_team_role_label UNIQUE (label)
);

CREATE TABLE team_member (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    product_id   bigint REFERENCES product,
    project_id   bigint REFERENCES project,
    user_id      bigint NOT NULL REFERENCES app_user,
    team_role_id bigint NOT NULL REFERENCES team_role,
    joined_on    date   NOT NULL,
    left_on      date,
    created_at   timestamptz NOT NULL DEFAULT now(),
    created_by   bigint REFERENCES app_user,
    updated_at   timestamptz NOT NULL DEFAULT now(),
    updated_by   bigint REFERENCES app_user,
    CONSTRAINT ck_team_member_subject CHECK (num_nonnulls(product_id, project_id) = 1),
    CONSTRAINT ck_team_member_dates CHECK (left_on >= joined_on)
);
-- 同一人在同一團隊可有多個角色，但同一角色不重複；離開後可以再加入
CREATE UNIQUE INDEX uq_team_member_current ON team_member (product_id, project_id, user_id, team_role_id)
    NULLS NOT DISTINCT WHERE left_on IS NULL;
CREATE INDEX ix_team_member_project ON team_member (project_id);
CREATE INDEX ix_team_member_user ON team_member (user_id) WHERE left_on IS NULL;

INSERT INTO lifecycle_template (subject, name, version_no, status) VALUES
    ('PRODUCT', '預設產品階段', 1, 'ACTIVE'),
    ('PROJECT', '預設專案階段', 1, 'ACTIVE');

INSERT INTO lifecycle_phase (template_id, code, label, category, requires_ec, sort_order)
SELECT t.id, p.code, p.label, p.category, p.requires_ec, p.sort_order
FROM (VALUES
    ('PRODUCT', 'CONCEPT', '概念', 'PLANNING', false, 1),
    ('PRODUCT', 'DEVELOPMENT', '開發', 'DEVELOPMENT', false, 2),
    ('PRODUCT', 'PILOT', '試產', 'PILOT', false, 3),
    ('PRODUCT', 'PRODUCTION', '量產', 'PRODUCTION', true, 4),
    ('PRODUCT', 'DISCONTINUED', '停產', 'DISCONTINUED', true, 5),
    ('PROJECT', 'PROPOSAL', '提案', 'PLANNING', false, 1),
    ('PROJECT', 'PLANNING', '規劃', 'PLANNING', false, 2),
    ('PROJECT', 'EVT', 'EVT', 'DEVELOPMENT', false, 3),
    ('PROJECT', 'DVT', 'DVT', 'DEVELOPMENT', false, 4),
    ('PROJECT', 'PVT', 'PVT', 'PILOT', false, 5),
    ('PROJECT', 'CLOSED', '結案', 'CLOSED', false, 6)
) AS p(subject, code, label, category, requires_ec, sort_order)
JOIN lifecycle_template t ON t.subject = p.subject;

INSERT INTO team_role (code, label, can_edit, can_manage) VALUES
    ('RD_LEAD', '研發主管', false, false),
    ('PROJECT_MANAGER', '專案經理', false, true),
    ('PRODUCT_MANAGER', '產品經理', false, true),
    ('RD_MEMBER', '研發成員', true, false),
    ('QA_REP', '品保代表', false, false),
    ('PURCHASING_REP', '採購代表', false, false),
    ('MANUFACTURING_REP', '製造代表', false, false),
    ('DOC_CONTROL_REP', '文管代表', false, false),
    ('MEMBER', '一般成員', false, false);
