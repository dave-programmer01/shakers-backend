CREATE TABLE login_codes (
                             id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                             email VARCHAR(255) NOT NULL,
                             code_hash VARCHAR(255) NOT NULL,
                             expires_at TIMESTAMPTZ NOT NULL,
                             attempts INT NOT NULL DEFAULT 0,
                             consumed_at TIMESTAMPTZ,
                             created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_login_codes_email ON login_codes (email);
