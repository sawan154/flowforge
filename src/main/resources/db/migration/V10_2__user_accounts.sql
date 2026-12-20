CREATE TABLE flowforge_users (
    id UUID PRIMARY KEY,
    email VARCHAR(254) COLLATE "C" NOT NULL UNIQUE,
    password_hash VARCHAR(60) COLLATE "C" NOT NULL,
    account_role VARCHAR(10) NOT NULL DEFAULT 'USER',
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ff_email_normalized CHECK (
        email = lower(email) AND email ~ '^[!-?A-~]+@[!-?A-~]+$'
    ),
    CONSTRAINT ff_role_known CHECK (account_role IN ('USER', 'ADMIN')),
    CONSTRAINT ff_bcrypt_format CHECK (
        password_hash ~ '^[$]2[aby][$](0[4-9]|[12][0-9]|3[01])[$][./A-Za-z0-9]{53}$'
    )
);
