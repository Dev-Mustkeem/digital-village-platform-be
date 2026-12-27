DO $seed$
DECLARE
    state_key uuid;
    district_key uuid;
    taluka_key uuid;
    village_key uuid;
BEGIN
    LOCK TABLE state, district, taluka, village IN SHARE ROW EXCLUSIVE MODE;

    IF NOT EXISTS (SELECT 1 FROM state WHERE lower(name) = 'maharashtra') THEN
        INSERT INTO state (id, code, name, active) VALUES (gen_random_uuid(), 'MH', 'Maharashtra', true);
    END IF;
    SELECT id INTO STRICT state_key FROM state WHERE lower(name) = 'maharashtra' AND active;
    UPDATE state SET contact_email = 'state.admin@gmail.com'
    WHERE id = state_key AND contact_email IS NULL;
    IF (SELECT contact_email FROM state WHERE id = state_key) IS DISTINCT FROM 'state.admin@gmail.com' THEN
        RAISE EXCEPTION 'Existing Maharashtra contact differs from the seed';
    END IF;

    IF NOT EXISTS (SELECT 1 FROM district WHERE state_id = state_key AND lower(name) = 'nagpur') THEN
        INSERT INTO district (id, state_id, code, name, active)
        VALUES (gen_random_uuid(), state_key, 'NAGPUR', 'Nagpur', true);
    END IF;
    SELECT id INTO STRICT district_key FROM district
    WHERE state_id = state_key AND lower(name) = 'nagpur' AND active;
    UPDATE district SET contact_email = 'district.admin@gmail.com' WHERE id = district_key AND contact_email IS NULL;
    IF (SELECT contact_email FROM district WHERE id = district_key) IS DISTINCT FROM 'district.admin@gmail.com' THEN
        RAISE EXCEPTION 'Existing Nagpur district contact differs from the seed';
    END IF;

    IF NOT EXISTS (SELECT 1 FROM taluka WHERE district_id = district_key AND lower(name) = 'nagpur') THEN
        INSERT INTO taluka (id, district_id, code, name, active)
        VALUES (gen_random_uuid(), district_key, 'NAGPUR', 'Nagpur', true);
    END IF;
    SELECT id INTO STRICT taluka_key FROM taluka
    WHERE district_id = district_key AND lower(name) = 'nagpur' AND active;
    UPDATE taluka SET contact_email = 'taluka.admin@gmail.com' WHERE id = taluka_key AND contact_email IS NULL;
    IF (SELECT contact_email FROM taluka WHERE id = taluka_key) IS DISTINCT FROM 'taluka.admin@gmail.com' THEN
        RAISE EXCEPTION 'Existing Nagpur taluka contact differs from the seed';
    END IF;

    IF NOT EXISTS (SELECT 1 FROM village WHERE taluka_id = taluka_key AND lower(name) = 'satnavari') THEN
        INSERT INTO village (id, taluka_id, code, name, active)
        VALUES (gen_random_uuid(), taluka_key, 'SATNAVARI', 'Satnavari', true);
    END IF;
    SELECT id INTO STRICT village_key FROM village
    WHERE taluka_id = taluka_key AND lower(name) = 'satnavari' AND active;
    UPDATE village SET contact_email = 'vllage.admin@gmail.com' WHERE id = village_key AND contact_email IS NULL;
    IF (SELECT contact_email FROM village WHERE id = village_key) IS DISTINCT FROM 'vllage.admin@gmail.com' THEN
        RAISE EXCEPTION 'Existing Satnavari contact differs from the seed';
    END IF;
END
$seed$;
