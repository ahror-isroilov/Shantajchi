CREATE TABLE groups
(
    id             BIGSERIAL PRIMARY KEY,
    group_id       BIGINT      NOT NULL UNIQUE, -- Telegram chat ID
    owner_id       BIGINT      NOT NULL,
    title          VARCHAR(255),
    language       VARCHAR(10) NOT NULL DEFAULT 'uz',
    active         BOOLEAN     NOT NULL DEFAULT TRUE,
    added_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_active_at TIMESTAMPTZ
);

CREATE TABLE group_config
(
    id            BIGSERIAL PRIMARY KEY,
    group_id      BIGINT       NOT NULL UNIQUE REFERENCES groups (group_id) ON DELETE CASCADE,
    bot_name      VARCHAR(100) NOT NULL DEFAULT 'Shantajchi',
    base_mood     VARCHAR(50)  NOT NULL DEFAULT 'neutral',
    response_rate SMALLINT     NOT NULL DEFAULT 50 CHECK (response_rate BETWEEN 0 AND 100),
    custom_prompt TEXT,
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE bot_mood
(
    group_id   BIGINT      NOT NULL UNIQUE REFERENCES groups (group_id) ON DELETE CASCADE,
    mood       VARCHAR(50) NOT NULL DEFAULT 'neutral',
    energy     SMALLINT    NOT NULL DEFAULT 60 CHECK (energy BETWEEN 0 AND 100),
    reason     TEXT,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (group_id)
);

CREATE TABLE owner_directives
(
    id         BIGSERIAL PRIMARY KEY,
    group_id   BIGINT      NOT NULL REFERENCES groups (group_id) ON DELETE CASCADE,
    owner_id   BIGINT      NOT NULL,
    raw_text   TEXT        NOT NULL,
    directive  TEXT        NOT NULL,
    active     BOOLEAN     NOT NULL DEFAULT TRUE,
    issued_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ
);

CREATE INDEX idx_owner_directives_group_active
    ON owner_directives (group_id, active)
    WHERE active = TRUE;


CREATE TABLE member_profiles
(
    group_id      BIGINT      NOT NULL REFERENCES groups (group_id) ON DELETE CASCADE,
    user_id       BIGINT      NOT NULL,
    name          TEXT,
    traits        TEXT,
    bot_attitude  TEXT        NOT NULL DEFAULT 'neutral',
    speech_style  TEXT,
    catchphrases  TEXT, -- JSON array: ["bro","davay","nima gap"]
    joke_patterns TEXT,
    last_updated  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (group_id, user_id)
);

CREATE TABLE member_quotes
(
    id          BIGSERIAL PRIMARY KEY,
    group_id    BIGINT      NOT NULL,
    user_id     BIGINT      NOT NULL,
    quote       TEXT        NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_member_quotes_group
        FOREIGN KEY (group_id) REFERENCES groups (group_id) ON DELETE CASCADE,
    CONSTRAINT fk_member_quotes_profile
        FOREIGN KEY (group_id, user_id)
            REFERENCES member_profiles (group_id, user_id) ON DELETE CASCADE
);

CREATE INDEX idx_member_quotes_group_user
    ON member_quotes (group_id, user_id, recorded_at DESC);


CREATE TYPE lore_type AS ENUM (
    'INSIDE_JOKE',
    'RECURRING_DRAMA',
    'CATCHPHRASE',
    'GROUP_DYNAMIC'
    );

CREATE TABLE group_lore
(
    group_id     BIGINT       NOT NULL REFERENCES groups (group_id) ON DELETE CASCADE,
    key          VARCHAR(100) NOT NULL,
    summary      TEXT         NOT NULL,
    type         lore_type    NOT NULL DEFAULT 'INSIDE_JOKE',
    last_updated TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    PRIMARY KEY (group_id, key)
);

CREATE TABLE conversation_snapshots
(
    group_id        BIGINT      NOT NULL REFERENCES groups (group_id) ON DELETE CASCADE,
    state           VARCHAR(30) NOT NULL DEFAULT 'CASUAL',
    momentum        SMALLINT    NOT NULL DEFAULT 0 CHECK (momentum BETWEEN 0 AND 100),
    topic           TEXT,
    hot_participant VARCHAR(100),
    bot_should_join BOOLEAN     NOT NULL DEFAULT FALSE,
    join_reason     TEXT,
    captured_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (group_id)
);

CREATE TYPE media_type AS ENUM ('ST', 'GIF', 'VOICE');

CREATE TYPE media_group AS ENUM (
    'lmao', 'roast', 'cringe', 'clown', 'fire', 'respect',
    'award', 'aura', 'npc', 'malades', 'sad',
    'wtf', 'awkward', 'excited', 'weird', 'agree',
    'disgusted', 'disappointed', 'politician'
    );

CREATE TABLE media_items
(
    id          BIGSERIAL PRIMARY KEY,
    type        media_type  NOT NULL,
    grp         media_group NOT NULL,
    file_id     TEXT        NOT NULL,
    description TEXT,
    active      BOOLEAN     NOT NULL DEFAULT TRUE,
    added_at    TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_media_items_type_grp_active
    ON media_items (type, grp)
    WHERE active = TRUE;

CREATE UNIQUE INDEX idx_media_items_file_id
    ON media_items (file_id);



INSERT INTO media_items (type, grp, file_id, description)
VALUES

-- Stickers
('ST', 'lmao', 'CAACAgIAAxkBAAEC6oppsWecJdZdiENrFMmquTP6RvAQ9wACiAADyBxfFaBOJQUfFU8tOgQ', 'Sad cat laughing'),
('ST', 'lmao', 'CAACAgUAAxkBAAEC6tJpsdEeuTyDYK8-MRw7NsnoggtwYQACBAIAAhzWsVSRMYPolFratzoE', 'Laughing sticker'),
('ST', 'respect', 'CAACAgUAAxkBAAEC6pJpsWfSciynOsjc_Xm4--8YL1s1PAACagIAArmbsVR8qQINlhcFqDoE', 'Legend sticker'),
('ST', 'respect', 'CAACAgIAAxkBAAEC6tZpsdFqa1cgM_ZNtwIlu6ayPfyHEwACtj8AAuxd4UjuHpMRIrrcuToE', 'Praying / respect'),
('ST', 'cringe', 'CAACAgUAAxkBAAEC6pZpsWfi5LzG5f3qBQABUrWAyFt8dfAAAk4CAAJaRrFUii32UPb6NKY6BA', 'Ugly cat leaving'),
('ST', 'cringe', 'CAACAgIAAxkBAAEC6uJpsdIMtpNj_zlwHghjGaolj2avDwACPRgAAqbxcR4rMdfdRxI9ODoE', 'Rude / cringe'),
('ST', 'clown', 'CAACAgIAAxkBAAEC6rJpsWhODJBJWAVJzl0tjDKtYQb1MgACwjcAAkcXyUq6-pxYkf7TsDoE', 'Pshnh clown'),
('ST', 'clown', 'CAACAgIAAxkBAAEC6tppsdG6IagAAXHamKCZ0HHfjCy8EOQAAreBAAKmxflJ4rQ6ASVZYOw6BA', 'No way'),
('ST', 'fire', 'CAACAgUAAxkBAAEC6pppsWfn6bnVHf6PMvpo112o-T2RSwACKwIAAjaouVQzn66F_PY92ToE', 'Genialno / fire'),
('ST', 'aura', 'CAACAgUAAxkBAAEC6p5psWfrO93pbr63b93eSiwD4SFpmwACBAIAAq7UuVRtCcD5nwsXYToE', 'Aura cat'),
('ST', 'award', 'CAACAgUAAxkBAAEC6o5psWfJrR7-wgbtCNApPm5y5OU-DQACcwEAAk58sFTOgjpr1fimzToE', 'Obama award'),
('ST', 'malades', 'CAACAgIAAxkBAAEC6q5psWhMrJlN5l4PdMenajEi4szQdwACaFYAApGB8UkloBK6_92ejDoE', 'Malades'),
('ST', 'roast', 'CAACAgIAAxkBAAEC6rZpsWhVr2I_XufcRyY4j9tNn1LREQAC1I8AAmkRCUgdeogG74syyjoE', 'Mutalib Hitler roast'),
('ST', 'roast', 'CAACAgIAAxkBAAEC6t5psdHd548x-5bASYVg7zvsVe-6mgACHIEAAqV3mUgdbnWcUh0nizoE', 'Harsh roast'),
('ST', 'npc', 'CAACAgQAAxkBAAEC6sppsdA_jXGP1tmcw_-j75YJL-0vQwACHBIAAkM4-FKTphrmy4fERjoE', 'Toast / npc'),
('ST', 'npc', 'CAACAgUAAxkBAAEC6s5psdDSSdHKk1SrfqQ2qKpjW9nSawACmQEAArj4uVSF29Y5iFK__DoE', 'What'),

-- GIFs
('GIF', 'awkward', 'CgACAgIAAxkBAAEC6qJpsWf9oCxnosobo2ksenisjxn6owACHRQAArExwErBsTA4GB40dzoE', 'Awkward silence'),
('GIF', 'wtf', 'CgACAgQAAxkBAAEC6qZpsWgipKKnS0R7_hRkmsYFKmJFlgACggMAAmy0EVDUvwnU09mlkzoE', 'WTF reaction'),
('GIF', 'politician', 'CgACAgIAAxkBAAEC6qppsWgtBNKRQWvAzHDrcprW6Bb1MAAC6hIAAt9PSEsg1vre-Mgi4DoE', 'Mirziyoyev'),
('GIF', 'excited', 'CgACAgIAAxkBAAEC6uZpsdIn1Uj1bi4lYquYU_IML-EWlwACBwEAApvtkUtVJonjCmD1IjoE', 'Tuf tuf excited'),
('GIF', 'weird', 'CgACAgIAAxkBAAEC6uppsdKGOXFyJpUR-Zzxr3PRahWMtwACsxgAAqSOYEuH5WovzQEpAAE6BA', 'Strange / weird'),
('GIF', 'agree', 'CgACAgQAAxkBAAEC6u5psdLD8B3JKw5lGiYYm1XWp7oSUwACTQMAAn8CBFPzOLzzq1qulDoE', 'Agree'),
('GIF', 'disgusted', 'CgACAgQAAxkBAAEC6vJpsdLiRtYtDaqOT-O2CtdX3D6SKQACYgUAAiiDjVAY1vm2hfJd0zoE', 'Eww disgusted'),
('GIF', 'disappointed', 'CgACAgIAAxkBAAEC6vZpsdMjMWBrnXM-m_oUgUWS6cRfsQACuyAAAgQleEofkp6IdeawXjoE',
 'Criticize / disappointed'),
('GIF', 'lmao', 'CgACAgIAAxkBAAEC6qJpsWf9oCxnosobo2ksenisjxn6owACHRQAArExwErBsTA4GB40dzoE', 'Lmao GIF'),

-- Voice clips
('VOICE', 'lmao', 'AwACAgQAAxkBAAEC6zppsyn8TcZQnpASvG1oDjPki8HzwAACiAIAAlHklFCaub79rKjh5ToE', 'rostan? seryozni 😂😂'),
('VOICE', 'wtf', 'AwACAgQAAxkBAAEC6zJpsyjQbTi6uUyfcQh_SA5afVknqwACjwIAAtP0vVGW5DjeM-v71joE', 'nima gaaaaaaaaaaaap?'),
('VOICE', 'award', 'AwACAgQAAxkBAAEC6y5psyjCwD9CefVsCf3QocvvbZ31GwACpQIAAloDlVABAAG5hPWRkBc6BA',
 'maqtov yorliq beringlar bunga'),
('VOICE', 'aura', 'AwACAgQAAxkBAAEC6yppsyizsveuJCeut79s4dYKyesukAACawIAAnUHjVAPD20wQb4wOjoE', 'auf... rizz'),
('VOICE', 'roast', 'AwACAgIAAxkBAAEC60ppsyu5Eg-gUhbKzhdsIXbTdkeBwQACsw4AAmmJkEiuOKyP3GgT_DoE',
 'nimalar deyapsan ey betofiq, tasqara'),
('VOICE', 'awkward', 'AwACAgQAAxkBAAEC6zZpsyjcXyYTsUoQtWivQPfMlwv8wwACcQIAAkYAAZVQuA9V6jgjqrY6BA',
 'no voice. just an awkward laughing'),
('VOICE', 'disappointed', 'AwACAgQAAxkBAAEC61JpsywFBaROGrjMjwWO7XAqpRqFwwACfwIAAtIclVD2mh_b7KJUlzoE',
 'oh, bunaqalar kopayib ketyabdi 😄'),
('VOICE', 'npc', 'AwACAgQAAxkBAAEC61ZpsywqiP9GGdP0iVWqBKNyJLtqxwACoAIAAkiHjVDE5yD5a2s8GzoE', 'assalomu alekuuuuum'),
('VOICE', 'fire', 'AwACAgQAAxkBAAEC61ppsyxCbF4PUrswz77ht3qw5WnbYQACdgIAAo9MHFA4be2nKeCH7ToE', 'akang kuchaydi uje'),
('VOICE', 'cringe', 'AwACAgQAAxkBAAEC615psyxS21t6KGf4jRbTzvX_JA5K3gACUgIAAj4IjVAIIz_cE4vvjzoE',
 'get the hell outa here!!!'),
('VOICE', 'clown', 'AwACAgQAAxkBAAEC62Zpsyx8cQFDLIW6_de5Sy4GIA9AjQACdQIAArX3lFDynDlGsAE2AzoE', 'enough! stop talking'),
('VOICE', 'malades', 'AwACAgQAAxkBAAEC62ppsyyk4BLgUbE7AtnXBe76y_icZQAClAIAAujbjFHSBGcLr8tHKzoE',
 'sandayam pul kopayib ketdi'),
('VOICE', 'cringe', 'AwACAgQAAxkBAAEC625psyy9lcg33ETbtSOoDPbAtmFzjQACBgcAAnKjRFHDjh_tXRlAkDoE', 'uyat emasmi a? 😄😄');