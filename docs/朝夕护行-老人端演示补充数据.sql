-- Zhaoxi Huxing: synthetic resident mobile demo fixture. MySQL 8.0.
-- Run only after init + seed + migrations 001-014 in a NEW isolated schema named elderly_care_demo.
-- Stop app writes while installing. Does not reset or overwrite existing rows.
-- The three numbers below are synthetic login identifiers, not real contact details.
SET NAMES utf8mb4;
DELIMITER $$
CREATE PROCEDURE zh_install_resident_demo_v1()
BEGIN
  DECLARE resident_uid BIGINT;
  DECLARE caregiver_uid BIGINT;
  DECLARE family_uid BIGINT;
  DECLARE elder_pk BIGINT;
  DECLARE caregiver_pk BIGINT;
  DECLARE existing_count INT DEFAULT 0;
  DECLARE EXIT HANDLER FOR SQLEXCEPTION
  BEGIN
    ROLLBACK;
    RESIGNAL;
  END;
  IF DATABASE() IS NULL OR DATABASE() <> 'elderly_care_demo' THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Select isolated elderly_care_demo schema first.';
  END IF;
  IF (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()
      AND table_name IN ('user','elder','caregiver','elder_caregiver','elder_family','resident_account',
           'resident_voice_request','care_dispatch_location','care_primary')) <> 9 THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Initialize schema and apply migrations 001-014 first.';
  END IF;
  START TRANSACTION;
  SELECT COUNT(*) INTO existing_count FROM `user`
  WHERE username IN ('zh-demo-resident-v1','zh-demo-caregiver-v1','zh-demo-family-v1')
     OR account IN ('zh-demo-resident-v1','zh-demo-caregiver-v1','zh-demo-family-v1')
     OR phone IN ('13800009971','13800009972','13800009973')
     OR email IN ('resident-v1@demo.example.invalid','caregiver-v1@demo.example.invalid','family-v1@demo.example.invalid');
  IF existing_count = 0 THEN
    IF EXISTS (SELECT 1 FROM elder WHERE remark='zh-demo-resident-v1 synthetic fixture'
         OR name='演示老人A' OR phone='13800009971')
       OR EXISTS (SELECT 1 FROM caregiver WHERE name='演示陪护A' OR phone='13800009972') THEN
      SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Existing profile conflict; no rows changed.';
    END IF;
    INSERT INTO `user` (username,password,real_name,role,status,community,account,phone,email,deleted)
      VALUES ('zh-demo-resident-v1',MD5('123456'),'演示老人A','resident','active','演示社区A','zh-demo-resident-v1','13800009971','resident-v1@demo.example.invalid',0);
    SET resident_uid=LAST_INSERT_ID();
    INSERT INTO `user` (username,password,real_name,role,status,community,account,phone,email,deleted)
      VALUES ('zh-demo-caregiver-v1',MD5('123456'),'演示陪护A','caregiver','active','演示社区A','zh-demo-caregiver-v1','13800009972','caregiver-v1@demo.example.invalid',0);
    SET caregiver_uid=LAST_INSERT_ID();
    INSERT INTO `user` (username,password,real_name,role,status,community,account,phone,email,deleted)
      VALUES ('zh-demo-family-v1',MD5('123456'),'演示家属A','elder','active','演示社区A','zh-demo-family-v1','13800009973','family-v1@demo.example.invalid',0);
    SET family_uid=LAST_INSERT_ID();

    INSERT INTO elder (name,gender,age,birth_date,phone,address,residence_type,remark,user_id,device_bound,deleted,care_community)
      VALUES ('演示老人A','MALE',78,DATE_SUB(CURDATE(),INTERVAL 78 YEAR),'13800009971','演示社区A 1号楼101（虚构地址）','PERMANENT','zh-demo-resident-v1 synthetic fixture',family_uid,0,0,'演示社区A');
    SET elder_pk=LAST_INSERT_ID();
    INSERT INTO caregiver(name,age,position,phone,address,status,user_id,community)
      VALUES ('演示陪护A',36,'CAREGIVER','13800009972','演示社区A（虚构地址）','ACTIVE',caregiver_uid,'演示社区A');
    SET caregiver_pk=LAST_INSERT_ID();
    INSERT INTO resident_account(user_id,elder_id) VALUES(resident_uid,elder_pk);
    INSERT INTO elder_caregiver(elder_id,elder_name,caregiver_id,caregiver_name,service_type,start_date,status,is_primary,is_deleted)
      VALUES(elder_pk,'演示老人A',caregiver_pk,'演示陪护A','DAILY_CARE',NOW(),'ACTIVE',1,0);
    INSERT INTO elder_family(elder_id,elder_name,family_name,relationship,phone,family_user_id,is_emergency,is_push,is_deleted)
      VALUES(elder_pk,'演示老人A','演示家属A','SON','13800009973',family_uid,1,1,0);
  ELSE
    -- If the exact fixture already exists, verify it; never change any row or reset passwords.
    IF existing_count <> 3 THEN
      SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Partial or conflicting demo accounts; no rows changed.';
    END IF;
    SELECT id INTO resident_uid FROM `user` WHERE username='zh-demo-resident-v1' AND account=username AND phone='13800009971'
       AND email='resident-v1@demo.example.invalid' AND role='resident' AND status='active' AND deleted=0;
    SELECT id INTO caregiver_uid FROM `user` WHERE username='zh-demo-caregiver-v1' AND account=username AND phone='13800009972'
       AND email='caregiver-v1@demo.example.invalid' AND role='caregiver' AND status='active' AND deleted=0;
    SELECT id INTO family_uid FROM `user` WHERE username='zh-demo-family-v1' AND account=username AND phone='13800009973'
       AND email='family-v1@demo.example.invalid' AND role='elder' AND status='active' AND deleted=0;
    IF resident_uid IS NULL OR caregiver_uid IS NULL OR family_uid IS NULL THEN
      SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Existing account differs from fixture; no rows changed.';
    END IF;
    SELECT e.id INTO elder_pk FROM resident_account r JOIN elder e ON e.id=r.elder_id
      WHERE r.user_id=resident_uid AND e.deleted=0 AND e.user_id=family_uid AND e.remark='zh-demo-resident-v1 synthetic fixture';
    SELECT id INTO caregiver_pk FROM caregiver WHERE user_id=caregiver_uid AND name='演示陪护A';
  END IF;
  IF elder_pk IS NULL OR caregiver_pk IS NULL
     OR NOT EXISTS (SELECT 1 FROM care_primary p WHERE p.elder_id=elder_pk AND p.caregiver_id=caregiver_pk AND p.user_id=caregiver_uid)
     OR NOT EXISTS (SELECT 1 FROM elder_family f WHERE f.elder_id=elder_pk AND f.family_user_id=family_uid AND f.is_deleted=0 AND f.is_push=1) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Demo relationship validation failed; no rows changed.';
  END IF;
  COMMIT;
  SELECT elderly_care_demo.user.id AS user_id, phone, role FROM elderly_care_demo.user
     WHERE elderly_care_demo.user.id IN (resident_uid,caregiver_uid,family_uid) ORDER BY role;
  SELECT elder_pk AS resident_elder_id, caregiver_pk AS primary_caregiver_id;
END$$
DELIMITER ;
CALL zh_install_resident_demo_v1();
DROP PROCEDURE zh_install_resident_demo_v1;