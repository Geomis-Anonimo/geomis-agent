-- Id público (uuid) de toda conversa: é o que o painel usa na URL e no BFF (só aceita uuid).
-- Conversas do painel ("web:<uuid>") mantêm o uuid que já tinham; as do WhatsApp (id = JID) ganham um novo.
ALTER TABLE agent_conversation ADD COLUMN public_id UUID;

UPDATE agent_conversation
   SET public_id = CASE
         WHEN conversation_id ~ '^web:[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
           THEN substring(conversation_id FROM 5)::uuid
         ELSE gen_random_uuid()
       END;

ALTER TABLE agent_conversation ALTER COLUMN public_id SET NOT NULL;
ALTER TABLE agent_conversation ALTER COLUMN public_id SET DEFAULT gen_random_uuid();
CREATE UNIQUE INDEX ux_agent_conversation_public_id ON agent_conversation (public_id);
