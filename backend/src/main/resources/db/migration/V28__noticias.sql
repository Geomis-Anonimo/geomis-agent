-- Módulo Notícias (REGRAS.md 23). Lista geral: fontes, categorias, notícias e palavras-chave não têm dono.
-- Só lida/favorita é por usuário (noticia_estado.owner). Nada de texto completo: título, resumo curto e link.

CREATE TABLE noticia_categoria (
  id    BIGSERIAL PRIMARY KEY,
  nome  VARCHAR(40) NOT NULL,
  ordem INT         NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_noticia_categoria_nome ON noticia_categoria (lower(nome));

CREATE TABLE noticia_fonte (
  id           BIGSERIAL PRIMARY KEY,
  nome         VARCHAR(80)  NOT NULL,
  url          VARCHAR(500) NOT NULL,
  categoria_id BIGINT       NOT NULL REFERENCES noticia_categoria(id),
  idioma       VARCHAR(2)   NOT NULL CHECK (idioma IN ('PT','EN')),
  ativa        BOOLEAN      NOT NULL DEFAULT TRUE,
  estado       VARCHAR(12)  NOT NULL DEFAULT 'aguardando', -- aguardando | ok | aviso | bloqueado | limitado | erro
  mensagem     VARCHAR(300),
  itens        INT          NOT NULL DEFAULT 0,             -- itens encontrados na última busca
  ultima_busca TIMESTAMPTZ,
  criada_em    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_noticia_fonte_url ON noticia_fonte (url);

CREATE TABLE noticia (
  id           BIGSERIAL PRIMARY KEY,
  fonte_id     BIGINT        NOT NULL REFERENCES noticia_fonte(id) ON DELETE CASCADE,
  chave        VARCHAR(1000) NOT NULL,                     -- guid do item ou link normalizado
  titulo       VARCHAR(300)  NOT NULL,
  resumo       VARCHAR(400)  NOT NULL DEFAULT '',          -- texto limpo, até ~300 caracteres
  link         VARCHAR(1000) NOT NULL,
  publicada_em TIMESTAMPTZ   NOT NULL,
  coletada_em  TIMESTAMPTZ   NOT NULL DEFAULT now(),
  avisada_em   TIMESTAMPTZ
);
CREATE UNIQUE INDEX ux_noticia_chave ON noticia (fonte_id, chave);
CREATE INDEX ix_noticia_publicada ON noticia (publicada_em DESC);

-- Lida/favorita de cada usuário.
CREATE TABLE noticia_estado (
  owner      VARCHAR(255) NOT NULL CHECK (owner <> '*'),
  noticia_id BIGINT       NOT NULL REFERENCES noticia(id) ON DELETE CASCADE,
  lida       BOOLEAN      NOT NULL DEFAULT FALSE,
  favorita   BOOLEAN      NOT NULL DEFAULT FALSE,
  PRIMARY KEY (owner, noticia_id)
);
CREATE INDEX ix_noticia_estado_fav ON noticia_estado (noticia_id) WHERE favorita;

CREATE TABLE noticia_palavra (
  id           BIGSERIAL PRIMARY KEY,
  palavra      VARCHAR(60) NOT NULL,
  categoria_id BIGINT REFERENCES noticia_categoria(id) ON DELETE CASCADE, -- null = todas as categorias
  ativa        BOOLEAN     NOT NULL DEFAULT TRUE
);

-- Quais palavras já foram avisadas para cada notícia (nunca avisa duas vezes).
CREATE TABLE noticia_aviso (
  noticia_id BIGINT       NOT NULL REFERENCES noticia(id) ON DELETE CASCADE,
  palavra    VARCHAR(60)  NOT NULL,
  enviado_em TIMESTAMPTZ  NOT NULL DEFAULT now(),
  PRIMARY KEY (noticia_id, palavra)
);

CREATE TABLE noticia_config (
  chave VARCHAR(40) PRIMARY KEY,
  valor VARCHAR(200) NOT NULL
);
INSERT INTO noticia_config (chave, valor) VALUES
  ('hora', '06:00'), ('retencao_dias', '30'), ('ativa', 'true'), ('modo_aviso', 'busca');

-- Categorias e fontes iniciais (o admin edita depois).
INSERT INTO noticia_categoria (nome, ordem) VALUES
  ('Segurança', 1), ('Brasil', 2), ('Mundo', 3), ('Nuvem e dev', 4), ('Linguagens', 5), ('Cinema', 6);

INSERT INTO noticia_fonte (nome, url, categoria_id, idioma)
SELECT f.nome, f.url, c.id, f.idioma FROM (VALUES
  ('The Hacker News',   'https://feeds.feedburner.com/TheHackersNews',  'Segurança',   'EN'),
  ('Krebs on Security', 'https://krebsonsecurity.com/feed/',            'Segurança',   'EN'),
  ('BleepingComputer',  'https://www.bleepingcomputer.com/feed/',       'Segurança',   'EN'),
  ('Tecnoblog',         'https://tecnoblog.net/feed/',                  'Brasil',      'PT'),
  ('Canaltech',         'https://canaltech.com.br/rss/',                'Brasil',      'PT'),
  ('Hacker News',       'https://news.ycombinator.com/rss',             'Mundo',       'EN'),
  ('TechCrunch',        'https://techcrunch.com/feed/',                 'Mundo',       'EN'),
  ('The Verge',         'https://www.theverge.com/rss/index.xml',       'Mundo',       'EN'),
  ('Google Cloud Blog', 'https://cloudblog.withgoogle.com/rss/',        'Nuvem e dev', 'EN'),
  ('GitHub Blog',       'https://github.blog/feed/',                    'Nuvem e dev', 'EN'),
  ('Node.js',           'https://nodejs.org/en/feed/blog.xml',          'Linguagens',  'EN'),
  ('PHP',               'https://www.php.net/feed.atom',                'Linguagens',  'EN'),
  ('Inside Java',       'https://inside.java/feed.xml',                 'Linguagens',  'EN'),
  ('Go',                'https://go.dev/blog/feed.atom',                'Linguagens',  'EN'),
  ('Spring',            'https://spring.io/blog.atom',                  'Linguagens',  'EN'),
  ('Rust',              'https://blog.rust-lang.org/feed.xml',          'Linguagens',  'EN')
) AS f(nome, url, categoria, idioma)
JOIN noticia_categoria c ON c.nome = f.categoria;
