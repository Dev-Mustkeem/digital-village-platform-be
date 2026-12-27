ALTER TABLE citizen_profile ADD COLUMN full_name text
    CHECK (full_name IS NULL OR char_length(full_name) BETWEEN 1 AND 160);

CREATE TABLE citizen_contact (
    account_id uuid PRIMARY KEY REFERENCES citizen_access_grant(account_id) DEFERRABLE INITIALLY DEFERRED,
    email text COLLATE "C" NOT NULL UNIQUE CHECK (email = lower(email) AND char_length(email) BETWEEN 3 AND 254),
    phone_number text COLLATE "C" NOT NULL UNIQUE CHECK (phone_number ~ '^\+[1-9][0-9]{7,14}$')
);
