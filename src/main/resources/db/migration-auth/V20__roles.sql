-- Roles become data instead of a closed enum: an admin creates and deletes them at runtime.
-- USER and ADMIN are the starter's own and can never be deleted.
CREATE TABLE roles (
    id          UUID PRIMARY KEY,
    name        VARCHAR(50)  NOT NULL UNIQUE,
    description VARCHAR(255),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version     BIGINT       NOT NULL DEFAULT 0
);

INSERT INTO roles (id, name, description) VALUES
    (gen_random_uuid(), 'USER', 'Every account'),
    (gen_random_uuid(), 'ADMIN', 'Starter administration');

-- Any other role already assigned keeps working: give it a row before the foreign key arrives.
INSERT INTO roles (id, name)
SELECT gen_random_uuid(), r.role
FROM (SELECT DISTINCT role FROM user_roles WHERE role NOT IN ('USER', 'ADMIN')) r;

-- The database refuses to delete a role that is still assigned, even if two requests race.
ALTER TABLE user_roles
    ADD CONSTRAINT fk_user_roles_role FOREIGN KEY (role) REFERENCES roles (name) ON DELETE RESTRICT;
