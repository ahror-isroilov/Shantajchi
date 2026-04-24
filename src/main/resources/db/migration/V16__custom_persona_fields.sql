ALTER TABLE registered_bots
    ADD COLUMN persona_description TEXT,
    ADD COLUMN persona_icon        VARCHAR(10),
    ADD COLUMN persona_color       VARCHAR(7);

COMMENT ON COLUMN registered_bots.persona_description IS
    'Owner-written (and optionally Gemini-optimized) plain-language description of the custom persona. '
    'Only used when persona_template = ''CUSTOM''.';

COMMENT ON COLUMN registered_bots.persona_icon IS
    'Single emoji chosen by Gemini to represent the custom persona visually. '
    'Only populated for CUSTOM persona. Frontend uses this for avatar/icon display.';

COMMENT ON COLUMN registered_bots.persona_color IS
    'Hex color (e.g. #6C63FF) chosen by Gemini to match the custom persona tone. '
    'Only populated for CUSTOM persona. Frontend uses this for accent/badge coloring.';