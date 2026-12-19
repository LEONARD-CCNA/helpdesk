-- All times are stored in UTC. The app converts to the office's time zone for display.

CREATE TABLE users (
  id                   BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
  email                VARCHAR(190) NOT NULL,
  name                 VARCHAR(120) NOT NULL,
  role                 VARCHAR(16)  NOT NULL,
  department           VARCHAR(80),
  password_hash        VARCHAR(255) NOT NULL,
  active               BOOLEAN      NOT NULL DEFAULT TRUE,
  must_change_password BOOLEAN      NOT NULL DEFAULT FALSE,
  created_at           DATETIME(3)  NOT NULL,
  CONSTRAINT uq_users_email UNIQUE (email),
  CONSTRAINT ck_users_role CHECK (role IN ('REQUESTER', 'AGENT', 'ADMIN'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE categories (
  id     INT         NOT NULL AUTO_INCREMENT PRIMARY KEY,
  name   VARCHAR(60) NOT NULL,
  active BOOLEAN     NOT NULL DEFAULT TRUE,
  CONSTRAINT uq_categories_name UNIQUE (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE tickets (
  id                BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
  subject           VARCHAR(200) NOT NULL,
  description       TEXT         NOT NULL,
  status            VARCHAR(16)  NOT NULL,
  priority          VARCHAR(8)   NOT NULL,
  category_id       INT          NOT NULL,
  requester_id      BIGINT       NOT NULL,
  assignee_id       BIGINT,
  created_at        DATETIME(3)  NOT NULL,
  updated_at        DATETIME(3)  NOT NULL,
  first_response_at DATETIME(3),
  resolved_at       DATETIME(3),
  closed_at         DATETIME(3),
  -- While a ticket waits on the requester its resolution clock stops; these record how long.
  paused_since      DATETIME(3),
  paused_minutes    INT          NOT NULL DEFAULT 0,
  response_due      DATETIME(3)  NOT NULL,
  resolution_due    DATETIME(3)  NOT NULL,
  version           INT          NOT NULL DEFAULT 0,
  CONSTRAINT fk_tickets_category  FOREIGN KEY (category_id)  REFERENCES categories (id),
  CONSTRAINT fk_tickets_requester FOREIGN KEY (requester_id) REFERENCES users (id),
  CONSTRAINT fk_tickets_assignee  FOREIGN KEY (assignee_id)  REFERENCES users (id),
  CONSTRAINT ck_tickets_status   CHECK (status IN ('NEW', 'OPEN', 'PENDING', 'RESOLVED', 'CLOSED')),
  CONSTRAINT ck_tickets_priority CHECK (priority IN ('LOW', 'NORMAL', 'HIGH', 'URGENT'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE INDEX ix_tickets_status_due ON tickets (status, resolution_due);
CREATE INDEX ix_tickets_assignee   ON tickets (assignee_id, status);
CREATE INDEX ix_tickets_requester  ON tickets (requester_id, created_at);

CREATE TABLE comments (
  id         BIGINT      NOT NULL AUTO_INCREMENT PRIMARY KEY,
  ticket_id  BIGINT      NOT NULL,
  author_id  BIGINT      NOT NULL,
  body       TEXT        NOT NULL,
  internal   BOOLEAN     NOT NULL DEFAULT FALSE,
  created_at DATETIME(3) NOT NULL,
  CONSTRAINT fk_comments_ticket FOREIGN KEY (ticket_id) REFERENCES tickets (id) ON DELETE CASCADE,
  CONSTRAINT fk_comments_author FOREIGN KEY (author_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE INDEX ix_comments_ticket ON comments (ticket_id, created_at);

-- Every change to a ticket, for its history and for reports.
CREATE TABLE ticket_events (
  id         BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
  ticket_id  BIGINT       NOT NULL,
  actor_id   BIGINT,
  kind       VARCHAR(24)  NOT NULL,
  old_value  VARCHAR(200),
  new_value  VARCHAR(200),
  created_at DATETIME(3)  NOT NULL,
  CONSTRAINT fk_events_ticket FOREIGN KEY (ticket_id) REFERENCES tickets (id) ON DELETE CASCADE,
  CONSTRAINT fk_events_actor  FOREIGN KEY (actor_id)  REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE INDEX ix_events_ticket ON ticket_events (ticket_id, created_at);
