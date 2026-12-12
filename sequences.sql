DO $$
BEGIN
CREATE SEQUENCE IF NOT EXISTS slot_seq START WITH 1 INCREMENT BY 50;
CREATE SEQUENCE IF NOT EXISTS agent_seq START WITH 1 INCREMENT BY 50;
CREATE SEQUENCE IF NOT EXISTS agent_assignment_seq START WITH 1 INCREMENT BY 50;
CREATE SEQUENCE IF NOT EXISTS conversation_seq START WITH 1 INCREMENT BY 50;

IF to_regclass('public.slot') IS NOT NULL THEN
    PERFORM setval('slot_seq', (SELECT COALESCE(MAX(id), 0) + 50 FROM slot));
END IF;
  IF to_regclass('public.agents') IS NOT NULL THEN
    PERFORM setval('agent_seq', (SELECT COALESCE(MAX(id), 0) + 50 FROM agents));
END IF;
  IF to_regclass('public.agent_assignments') IS NOT NULL THEN
    PERFORM setval('agent_assignment_seq', (SELECT COALESCE(MAX(id), 0) + 50 FROM agent_assignments));
END IF;
  IF to_regclass('public.conversations') IS NOT NULL THEN
    PERFORM setval('conversation_seq', (SELECT COALESCE(MAX(id), 0) + 50 FROM conversations));
END IF;
END $$;