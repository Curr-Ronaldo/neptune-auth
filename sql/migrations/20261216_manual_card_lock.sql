-- Additive upgrade; startup applies the same table creation automatically.
CREATE TABLE IF NOT EXISTS client_manual_card_lock (
    user_id BIGINT NOT NULL,
    card_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY(user_id,card_id),
    KEY idx_manual_lock_card(card_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Backfill only presently provable agent-ban identities; detached hardware has no inferred owner.
INSERT IGNORE INTO client_manual_card_lock(user_id,card_id,created_at)
SELECT u.id,c.id,CURRENT_TIMESTAMP(6)
FROM agent_card c JOIN client_user u
  ON c.user_id=u.id OR (c.user_id IS NULL AND c.machine_code=u.machine_code AND c.machine_code<>'')
WHERE c.deleted=0 AND u.deleted=0 AND c.status='disabled'
  AND c.disabled_by='agent-ban' AND COALESCE(c.login_guard_locked,0)=0;
