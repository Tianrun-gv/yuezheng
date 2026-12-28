-- 阅证的全部表。H2（MySQL 兼容模式）和 MySQL 8 用同一份，重复执行不会动已有数据。

CREATE TABLE IF NOT EXISTS sys_user (
  id            BIGINT PRIMARY KEY AUTO_INCREMENT,
  username      VARCHAR(32)  NOT NULL,
  password_hash VARCHAR(100) NOT NULL,
  role          VARCHAR(16)  NOT NULL COMMENT 'ADMIN / TEACHER / STUDENT',
  name          VARCHAR(20)  NOT NULL COMMENT '显示的代号，不用真名',
  enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
  login_version INT          NOT NULL DEFAULT 0 COMMENT '改密码或停用后加一，旧登录随之失效',
  created_at    DATETIME     NOT NULL,
  UNIQUE KEY uk_user_username (username)
);

CREATE TABLE IF NOT EXISTS clazz (
  id         BIGINT PRIMARY KEY AUTO_INCREMENT,
  name       VARCHAR(40) NOT NULL,
  created_at DATETIME    NOT NULL,
  UNIQUE KEY uk_clazz_name (name)
);

CREATE TABLE IF NOT EXISTS clazz_member (
  id       BIGINT PRIMARY KEY AUTO_INCREMENT,
  clazz_id BIGINT NOT NULL,
  user_id  BIGINT NOT NULL COMMENT '老师和学生都在这里，靠用户的角色区分',
  UNIQUE KEY uk_member (clazz_id, user_id),
  CONSTRAINT fk_member_clazz FOREIGN KEY (clazz_id) REFERENCES clazz (id),
  CONSTRAINT fk_member_user FOREIGN KEY (user_id) REFERENCES sys_user (id)
);

CREATE TABLE IF NOT EXISTS topic (
  id           BIGINT PRIMARY KEY AUTO_INCREMENT,
  code         VARCHAR(24)  NULL COMMENT '内置题目的编号，自建的为空',
  owner_id     BIGINT       NULL COMMENT '自建题目的老师，内置的为空',
  name         VARCHAR(40)  NOT NULL,
  genre        VARCHAR(40)  NOT NULL,
  min_chars    INT          NOT NULL,
  material     TEXT         NOT NULL,
  requirements TEXT         NOT NULL,
  source       VARCHAR(200) NOT NULL,
  created_at   DATETIME     NOT NULL,
  updated_at   DATETIME     NOT NULL,
  UNIQUE KEY uk_topic_code (code),
  CONSTRAINT fk_topic_owner FOREIGN KEY (owner_id) REFERENCES sys_user (id)
);

CREATE TABLE IF NOT EXISTS topic_exemplar (
  id       BIGINT PRIMARY KEY AUTO_INCREMENT,
  topic_id BIGINT       NOT NULL,
  seq      INT          NOT NULL,
  title    VARCHAR(60)  NOT NULL,
  content  TEXT         NOT NULL,
  grade    VARCHAR(8)   NOT NULL,
  note     VARCHAR(500) NOT NULL,
  source   VARCHAR(200) NOT NULL,
  CONSTRAINT fk_exemplar_topic FOREIGN KEY (topic_id) REFERENCES topic (id)
);

CREATE TABLE IF NOT EXISTS topic_card (
  topic_id   BIGINT PRIMARY KEY,
  content    TEXT        NOT NULL COMMENT '审题卡 JSON：core、on_topic、off_topic、limits',
  author     VARCHAR(8)  NOT NULL COMMENT 'AI / 老师',
  topic_hash VARCHAR(64) NOT NULL COMMENT '写卡时的题目指纹，题目改过就对不上',
  updated_at DATETIME    NOT NULL,
  CONSTRAINT fk_card_topic FOREIGN KEY (topic_id) REFERENCES topic (id)
);

CREATE TABLE IF NOT EXISTS assignment (
  id          BIGINT PRIMARY KEY AUTO_INCREMENT,
  topic_id    BIGINT   NOT NULL,
  clazz_id    BIGINT   NOT NULL,
  teacher_id  BIGINT   NOT NULL,
  due_at      DATETIME NULL,
  timed       BOOLEAN  NOT NULL COMMENT '限时测试，AI 引导一律关闭',
  allow_guide BOOLEAN  NOT NULL COMMENT '是否允许 AI 引导构思',
  created_at  DATETIME NOT NULL,
  KEY idx_assignment_clazz (clazz_id),
  CONSTRAINT fk_assignment_topic FOREIGN KEY (topic_id) REFERENCES topic (id),
  CONSTRAINT fk_assignment_clazz FOREIGN KEY (clazz_id) REFERENCES clazz (id),
  CONSTRAINT fk_assignment_teacher FOREIGN KEY (teacher_id) REFERENCES sys_user (id)
);

CREATE TABLE IF NOT EXISTS writing_draft (
  id            BIGINT PRIMARY KEY AUTO_INCREMENT,
  assignment_id BIGINT      NOT NULL,
  student_id    BIGINT      NOT NULL,
  title         VARCHAR(60) NOT NULL,
  content       TEXT        NOT NULL,
  updated_at    DATETIME    NOT NULL,
  UNIQUE KEY uk_writing (assignment_id, student_id),
  CONSTRAINT fk_writing_assignment FOREIGN KEY (assignment_id) REFERENCES assignment (id),
  CONSTRAINT fk_writing_student FOREIGN KEY (student_id) REFERENCES sys_user (id)
);

CREATE TABLE IF NOT EXISTS essay (
  id            BIGINT PRIMARY KEY AUTO_INCREMENT,
  assignment_id BIGINT   NOT NULL,
  student_id    BIGINT   NOT NULL,
  created_at    DATETIME NOT NULL,
  UNIQUE KEY uk_essay (assignment_id, student_id),
  CONSTRAINT fk_essay_assignment FOREIGN KEY (assignment_id) REFERENCES assignment (id),
  CONSTRAINT fk_essay_student FOREIGN KEY (student_id) REFERENCES sys_user (id)
);

CREATE TABLE IF NOT EXISTS essay_version (
  id           BIGINT PRIMARY KEY AUTO_INCREMENT,
  essay_id     BIGINT       NOT NULL,
  n            INT          NOT NULL COMMENT '第几版',
  title        VARCHAR(60)  NOT NULL,
  content      TEXT         NOT NULL,
  status       VARCHAR(12)  NOT NULL COMMENT 'queued 排队 / running 评阅中 / waiting 要老师自己评 / done 有草稿 / error 出错',
  message      VARCHAR(500) NULL COMMENT 'waiting 或 error 的原因',
  tries        INT          NOT NULL DEFAULT 0 COMMENT '被驳回重评的次数',
  feedback     VARCHAR(300) NULL COMMENT '驳回时老师的意见，会交给下一次评分',
  draft_id     BIGINT       NULL COMMENT '当前的评分草稿',
  publication_id BIGINT     NULL COMMENT '学生现在看到的结果',
  submitted_at DATETIME     NOT NULL,
  UNIQUE KEY uk_version (essay_id, n),
  KEY idx_version_status (status, id),
  CONSTRAINT fk_version_essay FOREIGN KEY (essay_id) REFERENCES essay (id)
);

CREATE TABLE IF NOT EXISTS ai_draft (
  id          BIGINT PRIMARY KEY AUTO_INCREMENT,
  version_id  BIGINT       NOT NULL,
  status      VARCHAR(12)  NOT NULL COMMENT 'ready / attention 有疑点 / manual 老师自己评',
  flags       VARCHAR(200) NOT NULL COMMENT '疑点代码，逗号分隔',
  content     LONGTEXT     NOT NULL COMMENT '完整草稿 JSON',
  evidence    TEXT         NULL COMMENT '复核 agent 找的两面原句 JSON，不含它的结论',
  model       VARCHAR(60)  NULL,
  grader      VARCHAR(20)  NULL COMMENT '评分代码的版本',
  recorded_at VARCHAR(40)  NULL COMMENT '回放时，原来录制的时间',
  created_at  DATETIME     NOT NULL,
  KEY idx_draft_version (version_id),
  CONSTRAINT fk_draft_version FOREIGN KEY (version_id) REFERENCES essay_version (id)
);

CREATE TABLE IF NOT EXISTS ai_draft_item (
  id       BIGINT PRIMARY KEY AUTO_INCREMENT,
  draft_id BIGINT       NOT NULL,
  dim      VARCHAR(8)   NOT NULL COMMENT '内容 / 表达 / 发展等级',
  score    INT          NOT NULL,
  reason   VARCHAR(600) NOT NULL,
  UNIQUE KEY uk_draft_item (draft_id, dim),
  CONSTRAINT fk_item_draft FOREIGN KEY (draft_id) REFERENCES ai_draft (id)
);

CREATE TABLE IF NOT EXISTS teacher_review (
  version_id BIGINT PRIMARY KEY,
  accepted   BOOLEAN      NOT NULL COMMENT '看过疑点，采用两遍的平均分',
  punct      INT          NOT NULL COMMENT '标点扣分',
  show_stem  BOOLEAN      NOT NULL,
  note       VARCHAR(500) NOT NULL COMMENT '给学生的话',
  off_typos  TEXT         NOT NULL COMMENT '取消的错别字，位置列表 JSON',
  more_typos TEXT         NOT NULL COMMENT '老师补的错别字 JSON',
  off_advice VARCHAR(100) NOT NULL COMMENT '不发给学生的建议，序号 JSON',
  outcome    TEXT         NULL COMMENT '按老师目前意见算出的总分 JSON',
  updated_at DATETIME     NOT NULL,
  CONSTRAINT fk_review_version FOREIGN KEY (version_id) REFERENCES essay_version (id)
);

CREATE TABLE IF NOT EXISTS teacher_review_item (
  id         BIGINT PRIMARY KEY AUTO_INCREMENT,
  version_id BIGINT       NOT NULL,
  dim        VARCHAR(8)   NOT NULL,
  score      INT          NOT NULL,
  comment    VARCHAR(500) NULL COMMENT '和 AI 评语一样时为空',
  reason     VARCHAR(40)  NULL COMMENT '和 AI 分数不同的原因',
  note       VARCHAR(200) NOT NULL,
  UNIQUE KEY uk_review_item (version_id, dim),
  CONSTRAINT fk_review_item FOREIGN KEY (version_id) REFERENCES essay_version (id)
);

CREATE TABLE IF NOT EXISTS publication (
  id           BIGINT PRIMARY KEY AUTO_INCREMENT,
  version_id   BIGINT   NOT NULL,
  content      LONGTEXT NOT NULL COMMENT '发布时的快照 JSON，学生看到的全部内容',
  final_score  INT      NOT NULL,
  teacher_id   BIGINT   NOT NULL,
  published_at DATETIME NOT NULL,
  KEY idx_publication_version (version_id),
  CONSTRAINT fk_publication_version FOREIGN KEY (version_id) REFERENCES essay_version (id),
  CONSTRAINT fk_publication_teacher FOREIGN KEY (teacher_id) REFERENCES sys_user (id)
);

CREATE TABLE IF NOT EXISTS agent_run (
  id          BIGINT PRIMARY KEY AUTO_INCREMENT,
  version_id  BIGINT       NOT NULL,
  kind        VARCHAR(12)  NOT NULL COMMENT 'grade 评分流程 / review 疑点复核 agent',
  status      VARCHAR(12)  NOT NULL COMMENT 'running / done / failed',
  verdict     VARCHAR(12)  NULL COMMENT '复核 agent 的结论，只供评测，任何页面都不显示',
  result      TEXT         NULL,
  calls       INT          NOT NULL DEFAULT 0,
  seconds     DECIMAL(8,1) NOT NULL DEFAULT 0,
  model       VARCHAR(60)  NULL,
  started_at  DATETIME     NOT NULL,
  finished_at DATETIME     NULL,
  KEY idx_run_version (version_id),
  CONSTRAINT fk_run_version FOREIGN KEY (version_id) REFERENCES essay_version (id)
);

CREATE TABLE IF NOT EXISTS agent_step (
  id      BIGINT PRIMARY KEY AUTO_INCREMENT,
  run_id  BIGINT        NOT NULL,
  n       INT           NOT NULL,
  name    VARCHAR(60)   NOT NULL COMMENT '步骤名，或 agent 选的工具',
  detail  TEXT          NOT NULL COMMENT '参数和结果 JSON，或一句说明',
  seconds DECIMAL(8,1)  NOT NULL,
  KEY idx_step_run (run_id, n),
  CONSTRAINT fk_step_run FOREIGN KEY (run_id) REFERENCES agent_run (id)
);

CREATE TABLE IF NOT EXISTS audit_log (
  id         BIGINT PRIMARY KEY AUTO_INCREMENT,
  who_id     BIGINT        NULL COMMENT '空表示 AI 或系统',
  who        VARCHAR(20)   NOT NULL,
  event      VARCHAR(40)   NOT NULL,
  clazz_id   BIGINT        NULL,
  version_id BIGINT        NULL,
  topic_id   BIGINT        NULL,
  target     VARCHAR(120)  NOT NULL,
  detail     VARCHAR(1000) NOT NULL,
  created_at DATETIME      NOT NULL,
  KEY idx_audit_time (created_at),
  KEY idx_audit_clazz (clazz_id, id)
);

-- ---------- 构思引导 ----------
CREATE TABLE IF NOT EXISTS clazz_progress (
  clazz_id   BIGINT PRIMARY KEY,
  book       VARCHAR(20) NOT NULL COMMENT '学到哪一册，引导时只用这一册和以前的课文',
  updated_at DATETIME    NOT NULL,
  CONSTRAINT fk_progress_clazz FOREIGN KEY (clazz_id) REFERENCES clazz (id)
);

CREATE TABLE IF NOT EXISTS text_material (
  id         BIGINT PRIMARY KEY AUTO_INCREMENT,
  title      VARCHAR(60)  NOT NULL,
  author     VARCHAR(40)  NOT NULL,
  book       VARCHAR(20)  NOT NULL,
  themes     VARCHAR(60)  NOT NULL COMMENT '主题，空格分开',
  about      VARCHAR(100) NOT NULL COMMENT '自己写的一句“写了什么”，不存原文',
  enabled    BOOLEAN      NOT NULL COMMENT '启用后引导才会用',
  checked_by VARCHAR(20)  NULL COMMENT '哪位老师核对过，空表示还没有',
  updated_at DATETIME     NOT NULL,
  UNIQUE KEY uk_text (title, author)
);

CREATE TABLE IF NOT EXISTS news_material (
  id           BIGINT PRIMARY KEY AUTO_INCREMENT,
  title        VARCHAR(200) NOT NULL,
  source       VARCHAR(40)  NOT NULL,
  url          VARCHAR(300) NOT NULL,
  published_on DATE         NOT NULL,
  themes       VARCHAR(60)  NOT NULL,
  status       VARCHAR(8)   NOT NULL COMMENT 'pending 待审核 / used 学生可用 / no 不用',
  updated_at   DATETIME     NOT NULL,
  UNIQUE KEY uk_news (url)
);

CREATE TABLE IF NOT EXISTS guide_message (
  id            BIGINT PRIMARY KEY AUTO_INCREMENT,
  assignment_id BIGINT        NOT NULL,
  student_id    BIGINT        NOT NULL,
  n             INT           NOT NULL COMMENT '第几句，学生和引导一起编号',
  who           VARCHAR(8)    NOT NULL COMMENT 'student / guide',
  kind          VARCHAR(8)    NULL COMMENT 'ask 提问 / offer 给线索 / decline 拒绝代写 / enough 可以动笔 / care 需要关心',
  content       VARCHAR(500)  NOT NULL,
  question      VARCHAR(100)  NULL,
  ref           TEXT          NULL COMMENT '给的线索，当时的快照 JSON',
  steps         TEXT          NULL COMMENT 'agent 每一步做了什么 JSON，只给老师看',
  created_at    DATETIME      NOT NULL,
  UNIQUE KEY uk_guide (assignment_id, student_id, n),
  CONSTRAINT fk_guide_assignment FOREIGN KEY (assignment_id) REFERENCES assignment (id),
  CONSTRAINT fk_guide_student FOREIGN KEY (student_id) REFERENCES sys_user (id)
);

CREATE TABLE IF NOT EXISTS idea_card (
  id            BIGINT PRIMARY KEY AUTO_INCREMENT,
  assignment_id BIGINT       NOT NULL,
  student_id    BIGINT       NOT NULL,
  content       VARCHAR(200) NOT NULL COMMENT '学生自己的话',
  created_at    DATETIME     NOT NULL,
  KEY idx_card (assignment_id, student_id),
  CONSTRAINT fk_idea_assignment FOREIGN KEY (assignment_id) REFERENCES assignment (id),
  CONSTRAINT fk_idea_student FOREIGN KEY (student_id) REFERENCES sys_user (id)
);

CREATE TABLE IF NOT EXISTS signup (
  id            BIGINT PRIMARY KEY AUTO_INCREMENT,
  username      VARCHAR(32)  NOT NULL,
  password_hash VARCHAR(100) NOT NULL,
  role          VARCHAR(16)  NOT NULL COMMENT 'TEACHER / STUDENT',
  name          VARCHAR(20)  NOT NULL COMMENT '显示的代号，不用真名',
  clazz_text    VARCHAR(40)  NOT NULL COMMENT '申请人自己填的班级，管理员通过时再选真正的班',
  status        VARCHAR(16)  NOT NULL COMMENT 'PENDING / REJECTED，通过后变成正式账号并删掉这一行',
  reason        VARCHAR(100) NOT NULL COMMENT '没通过的原因，申请人登录时能看到',
  created_at    DATETIME     NOT NULL,
  UNIQUE KEY uk_signup_username (username)
);

CREATE TABLE IF NOT EXISTS question (
  id         BIGINT PRIMARY KEY AUTO_INCREMENT,
  version_id BIGINT       NOT NULL,
  about      VARCHAR(8)   NOT NULL COMMENT '问的是哪一项',
  content    VARCHAR(300) NOT NULL COMMENT '学生对评分或建议的疑问',
  asked_at   DATETIME     NOT NULL,
  reply      VARCHAR(500) NULL COMMENT '老师的回复，空表示还没回',
  teacher_id BIGINT       NULL,
  replied_at DATETIME     NULL,
  KEY idx_question_version (version_id),
  CONSTRAINT fk_question_version FOREIGN KEY (version_id) REFERENCES essay_version (id),
  CONSTRAINT fk_question_teacher FOREIGN KEY (teacher_id) REFERENCES sys_user (id)
);

CREATE TABLE IF NOT EXISTS showcase (
  id         BIGINT PRIMARY KEY AUTO_INCREMENT,
  version_id BIGINT       NOT NULL,
  teacher_id BIGINT       NOT NULL,
  note       VARCHAR(200) NOT NULL COMMENT '老师写的推荐理由，学生同意前能看到',
  status     VARCHAR(8)   NOT NULL COMMENT 'ASKED 等学生同意 / SHARED 全班可见 / DECLINED 学生不同意或收回',
  asked_at   DATETIME     NOT NULL,
  decided_at DATETIME     NULL,
  UNIQUE KEY uk_showcase_version (version_id),
  CONSTRAINT fk_showcase_version FOREIGN KEY (version_id) REFERENCES essay_version (id),
  CONSTRAINT fk_showcase_teacher FOREIGN KEY (teacher_id) REFERENCES sys_user (id)
);

CREATE TABLE IF NOT EXISTS photo (
  id            BIGINT PRIMARY KEY AUTO_INCREMENT,
  assignment_id BIGINT     NOT NULL,
  student_id    BIGINT     NOT NULL COMMENT '谁写的',
  uploader_id   BIGINT     NOT NULL COMMENT '谁传的，学生本人或替他录入的老师',
  version_id    BIGINT     NULL COMMENT '跟着哪一版交的，空表示还没交',
  image         MEDIUMBLOB NOT NULL COMMENT '手写稿照片，JPEG',
  found         TEXT       NOT NULL COMMENT '识别结果 JSON：title、text、doubts',
  created_at    DATETIME   NOT NULL,
  KEY idx_photo_owner (assignment_id, student_id),
  KEY idx_photo_version (version_id),
  CONSTRAINT fk_photo_assignment FOREIGN KEY (assignment_id) REFERENCES assignment (id),
  CONSTRAINT fk_photo_student FOREIGN KEY (student_id) REFERENCES sys_user (id),
  CONSTRAINT fk_photo_uploader FOREIGN KEY (uploader_id) REFERENCES sys_user (id),
  CONSTRAINT fk_photo_version FOREIGN KEY (version_id) REFERENCES essay_version (id)
);

CREATE TABLE IF NOT EXISTS recheck (
  version_id BIGINT PRIMARY KEY COMMENT '新交的这一版',
  base_id    BIGINT   NOT NULL COMMENT '和哪一版比，那一版已经发布',
  content    TEXT     NOT NULL COMMENT '逐条核对 JSON：建议、AI 的判断、改前改后的句子',
  teacher    TEXT     NOT NULL COMMENT '老师确认的结论 JSON：{序号: 改好了/改了一些/没改}，没确认的不发给学生',
  created_at DATETIME NOT NULL,
  CONSTRAINT fk_recheck_version FOREIGN KEY (version_id) REFERENCES essay_version (id),
  CONSTRAINT fk_recheck_base FOREIGN KEY (base_id) REFERENCES essay_version (id)
);
