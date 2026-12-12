-- Cópia dos grupos do WhatsApp conectado, no banco do Geomis (a Evolution é só o transporte).
-- Atualizada pelos eventos de grupo do webhook e por uma sincronização completa (ao conectar e diária).
-- Telas, regra de envio e monitoramentos leem daqui, sem esperar a Evolution.
CREATE TABLE whatsapp_group (
  jid         VARCHAR(120) PRIMARY KEY,
  name        VARCHAR(200) NOT NULL,
  size        INTEGER,                         -- participantes (null se a Evolution não informar)
  updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
