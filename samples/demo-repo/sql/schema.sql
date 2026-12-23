-- demo-repo 演示数据：3 张表、3 名志愿者、5 条事件、2 个账号
CREATE TABLE volunteer (
  volunteer_id BIGINT PRIMARY KEY AUTO_INCREMENT,
  name         VARCHAR(32) NOT NULL
);

CREATE TABLE event (
  event_id     BIGINT PRIMARY KEY AUTO_INCREMENT,
  volunteer_id BIGINT NOT NULL,
  kind         VARCHAR(16) NOT NULL
);

CREATE TABLE sys_user (
  user_id  BIGINT PRIMARY KEY AUTO_INCREMENT,
  username VARCHAR(32) NOT NULL,
  role     VARCHAR(16) NOT NULL
);

INSERT INTO volunteer (name) VALUES ('张敏'), ('李强'), ('王芳');

INSERT INTO event (volunteer_id, kind) VALUES
  (1, 'TNR'), (1, 'TNR'), (2, 'TNR'), (2, 'TNR'), (3, 'TNR');

INSERT INTO sys_user (username, role) VALUES ('admin', 'ADMIN'), ('vol1', 'VOLUNTEER');
