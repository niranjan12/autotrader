-- AutoTrader trade journal schema
-- Runs on every startup via spring.sql.init.mode=always
-- All statements are idempotent (IF NOT EXISTS)

CREATE TABLE IF NOT EXISTS trade_log (
    id              BIGINT          AUTO_INCREMENT PRIMARY KEY,
    trade_date      DATE            NOT NULL,
    open_time       DATETIME        NOT NULL,
    close_time      DATETIME        NULL,
    symbol          VARCHAR(100)    NOT NULL,
    mode            VARCHAR(10)     NOT NULL COMMENT 'PAPER or LIVE',
    direction       VARCHAR(10)     NOT NULL COMMENT 'LONG or SHORT',
    strategy        VARCHAR(100)    NULL,
    entry_price     DOUBLE          NOT NULL DEFAULT 0,
    stop_loss       DOUBLE          NOT NULL DEFAULT 0,
    take_profit     DOUBLE          NOT NULL DEFAULT 0,
    exit_price      DOUBLE          NOT NULL DEFAULT 0,
    rr_ratio        DOUBLE          NOT NULL DEFAULT 0,
    pnl_points      DOUBLE          NOT NULL DEFAULT 0,
    pnl_usd         DOUBLE          NOT NULL DEFAULT 0,
    outcome         VARCHAR(20)     NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN, WIN, LOSS, BREAKEVEN',
    session         VARCHAR(30)     NULL  COMMENT 'London, New York, etc.',
    regime          VARCHAR(50)     NULL,
    reason          TEXT            NULL,
    notes           TEXT            NULL,
    created_at      DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,

    INDEX idx_mode          (mode),
    INDEX idx_trade_date    (trade_date),
    INDEX idx_outcome       (outcome),
    INDEX idx_mode_date     (mode, trade_date)
);
