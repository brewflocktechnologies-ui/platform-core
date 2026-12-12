ALTER DATABASE allocation_db SET idle_in_transaction_session_timeout = '60s';
ALTER DATABASE allocation_db SET statement_timeout = '60s';
ALTER DATABASE allocation_db SET log_min_duration_statement = '500ms';
ALTER DATABASE allocation_db SET track_io_timing = on;
CREATE EXTENSION IF NOT EXISTS pg_stat_statements;

