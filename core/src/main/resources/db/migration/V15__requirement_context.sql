-- =====================================================================
-- RegBridge V15: a requirement's context (real data b5)
--
-- A list item such as "extent of insurance cover." can't be understood without the words printed around it: its
-- chapter's title, its paragraph's heading ("Prospectus"), that heading's cross-reference ("refer Regulation 9 (c) of
-- the Regulations") and the lead-in it completes ("Minimum Information to be given to customers at the time of
-- sale:"). Those words are stored as context: never part of verbatim_text, each piece as printed and labelled.
--
-- * import_item.context and requirement.context: null (no context) or a JSON array of at most 20 pieces
--   {"kind": chapter | heading | refers_to | lead_in, "label": 1-100 characters, "text": 1-2000 characters}.
-- * Both are fixed after insert: V7's import_item_fixed and V1's requirement_guard compare whole rows.
-- * Confirmation copies an item's context to the requirement it creates.
-- The service checks the same rules first (ContextPiece.valid); the CHECKs are the safety net.
-- =====================================================================

CREATE FUNCTION context_pieces_valid(pieces jsonb) RETURNS boolean
LANGUAGE sql IMMUTABLE AS $$
  SELECT pieces IS NULL OR (
    jsonb_typeof(pieces) = 'array'
    AND jsonb_array_length(pieces) BETWEEN 1 AND 20
    AND NOT EXISTS (
      SELECT 1 FROM jsonb_array_elements(pieces) AS piece
      WHERE jsonb_typeof(piece) IS DISTINCT FROM 'object'
         OR (SELECT count(*) FROM jsonb_object_keys(piece)) <> 3
         OR piece ->> 'kind' IS NULL OR piece ->> 'kind' NOT IN ('chapter', 'heading', 'refers_to', 'lead_in')
         OR jsonb_typeof(piece -> 'label') IS DISTINCT FROM 'string'
         OR length(btrim(piece ->> 'label')) NOT BETWEEN 1 AND 100
         OR jsonb_typeof(piece -> 'text') IS DISTINCT FROM 'string'
         OR length(btrim(piece ->> 'text')) NOT BETWEEN 1 AND 2000))
$$;

ALTER TABLE import_item ADD COLUMN context jsonb CONSTRAINT import_item_context_check CHECK (context_pieces_valid(context));
ALTER TABLE requirement ADD COLUMN context jsonb CONSTRAINT requirement_context_check CHECK (context_pieces_valid(context));
