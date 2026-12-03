INSERT INTO games (slug, name, category) VALUES ('pool', 'Pool', 'TABLE_GAME');
INSERT INTO games (slug, name, category) VALUES ('ping-pong', 'Ping Pong', 'TABLE_GAME');

INSERT INTO game_tables (game_id, name) SELECT id, 'Pool 1' FROM games WHERE slug = 'pool';
INSERT INTO game_tables (game_id, name) SELECT id, 'Pool 2' FROM games WHERE slug = 'pool';
INSERT INTO game_tables (game_id, name) SELECT id, 'Ping Pong 1' FROM games WHERE slug = 'ping-pong';
