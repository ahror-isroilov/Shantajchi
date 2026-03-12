CREATE TYPE media_type AS ENUM ('ST', 'GIF');

CREATE TYPE media_group AS ENUM (
    'lmao',
    'roast',
    'cringe',
    'clown',
    'fire',
    'respect',
    'award',
    'aura',
    'npc',
    'malades',
    'sad',
    'wtf',
    'awkward',
    'excited',
    'weird',
    'agree',
    'disgusted',
    'disappointed',
    'politician'
    );

CREATE TABLE media_items (
                             id          BIGSERIAL    PRIMARY KEY,
                             type        media_type   NOT NULL,
                             grp         media_group  NOT NULL,
                             file_id     TEXT         NOT NULL,
                             description TEXT,
                             active      BOOLEAN      NOT NULL DEFAULT TRUE,
                             added_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_media_items_type_grp_active
    ON media_items (type, grp)
    WHERE active = TRUE;

CREATE UNIQUE INDEX idx_media_items_file_id
    ON media_items (file_id);

INSERT INTO media_items (type, grp, file_id, description) VALUES


('ST', 'lmao',    'CAACAgIAAxkBAAEC6oppsWecJdZdiENrFMmquTP6RvAQ9wACiAADyBxfFaBOJQUfFU8tOgQ', 'Sad cat laughing'),
('ST', 'lmao',    'CAACAgUAAxkBAAEC6tJpsdEeuTyDYK8-MRw7NsnoggtwYQACBAIAAhzWsVSRMYPolFratzoE', 'Laughing sticker'),

('ST', 'respect', 'CAACAgUAAxkBAAEC6pJpsWfSciynOsjc_Xm4--8YL1s1PAACagIAArmbsVR8qQINlhcFqDoE', 'Legend sticker'),
('ST', 'respect', 'CAACAgIAAxkBAAEC6tZpsdFqa1cgM_ZNtwIlu6ayPfyHEwACtj8AAuxd4UjuHpMRIrrcuToE', 'Praying / respect'),

('ST', 'cringe',  'CAACAgUAAxkBAAEC6pZpsWfi5LzG5f3qBQABUrWAyFt8dfAAAk4CAAJaRrFUii32UPb6NKY6BA', 'Ugly cat leaving'),
('ST', 'cringe',  'CAACAgIAAxkBAAEC6uJpsdIMtpNj_zlwHghjGaolj2avDwACPRgAAqbxcR4rMdfdRxI9ODoE', 'Rude / cringe'),

('ST', 'clown',   'CAACAgIAAxkBAAEC6rJpsWhODJBJWAVJzl0tjDKtYQb1MgACwjcAAkcXyUq6-pxYkf7TsDoE', 'Pshnh clown'),
('ST', 'clown',   'CAACAgIAAxkBAAEC6tppsdG6IagAAXHamKCZ0HHfjCy8EOQAAreBAAKmxflJ4rQ6ASVZYOw6BA', 'No way'),

('ST', 'fire',    'CAACAgUAAxkBAAEC6pppsWfn6bnVHf6PMvpo112o-T2RSwACKwIAAjaouVQzn66F_PY92ToE', 'Genialno / fire'),

('ST', 'aura',    'CAACAgUAAxkBAAEC6p5psWfrO93pbr63b93eSiwD4SFpmwACBAIAAq7UuVRtCcD5nwsXYToE', 'Aura cat'),

('ST', 'award',   'CAACAgUAAxkBAAEC6o5psWfJrR7-wgbtCNApPm5y5OU-DQACcwEAAk58sFTOgjpr1fimzToE', 'Obama award'),

('ST', 'malades', 'CAACAgIAAxkBAAEC6q5psWhMrJlN5l4PdMenajEi4szQdwACaFYAApGB8UkloBK6_92ejDoE', 'Malades'),

('ST', 'roast',   'CAACAgIAAxkBAAEC6rZpsWhVr2I_XufcRyY4j9tNn1LREQAC1I8AAmkRCUgdeogG74syyjoE', 'Mutalib Hitler roast'),
('ST', 'roast',   'CAACAgIAAxkBAAEC6t5psdHd548x-5bASYVg7zvsVe-6mgACHIEAAqV3mUgdbnWcUh0nizoE', 'Harsh roast'),

('ST', 'npc',     'CAACAgQAAxkBAAEC6sppsdA_jXGP1tmcw_-j75YJL-0vQwACHBIAAkM4-FKTphrmy4fERjoE', 'Toast / npc'),
('ST', 'npc',     'CAACAgUAAxkBAAEC6s5psdDSSdHKk1SrfqQ2qKpjW9nSawACmQEAArj4uVSF29Y5iFK__DoE', 'What'),

('ST', 'sad',     'CAACAgIAAxkBAAEC6oppsWecJdZdiENrFMmquTP6RvAQ9wACiAADyBxfFaBOJQUfFU8tOgQ', 'Sad cat'),


('GIF', 'awkward',     'CgACAgIAAxkBAAEC6qJpsWf9oCxnosobo2ksenisjxn6owACHRQAArExwErBsTA4GB40dzoE', 'Awkward silence'),
('GIF', 'wtf',         'CgACAgQAAxkBAAEC6qZpsWgipKKnS0R7_hRkmsYFKmJFlgACggMAAmy0EVDUvwnU09mlkzoE', 'WTF reaction'),
('GIF', 'politician',  'CgACAgIAAxkBAAEC6qppsWgtBNKRQWvAzHDrcprW6Bb1MAAC6hIAAt9PSEsg1vre-Mgi4DoE', 'Mirziyoyev'),
('GIF', 'excited',     'CgACAgIAAxkBAAEC6uZpsdIn1Uj1bi4lYquYU_IML-EWlwACBwEAApvtkUtVJonjCmD1IjoE', 'Tuf tuf excited'),
('GIF', 'weird',       'CgACAgIAAxkBAAEC6uppsdKGOXFyJpUR-Zzxr3PRahWMtwACsxgAAqSOYEuH5WovzQEpAAE6BA', 'Strange / weird'),
('GIF', 'agree',       'CgACAgQAAxkBAAEC6u5psdLD8B3JKw5lGiYYm1XWp7oSUwACTQMAAn8CBFPzOLzzq1qulDoE', 'Agree'),
('GIF', 'disgusted',   'CgACAgQAAxkBAAEC6vJpsdLiRtYtDaqOT-O2CtdX3D6SKQACYgUAAiiDjVAY1vm2hfJd0zoE', 'Eww disgusted'),
('GIF', 'disappointed','CgACAgIAAxkBAAEC6vZpsdMjMWBrnXM-m_oUgUWS6cRfsQACuyAAAgQleEofkp6IdeawXjoE', 'Criticize / disappointed'),

('GIF', 'lmao',        'CgACAgIAAxkBAAEC6qJpsWf9oCxnosobo2ksenisjxn6owACHRQAArExwErBsTA4GB40dzoE', 'Lmao GIF');