-- Lyrics.
--
-- Full timed lyrics are behind the listener's own session: with a developer
-- token alone, `/v1/catalog/{sf}/songs/{id}/lyrics` answers
-- `404 "No related resources found for lyrics"`, and `include=lyrics` is
-- silently dropped from the relationships. The anonymous fallback is
-- `attributes.lyricsExcerpt`, a plain paragraph with no timing.
--
-- So the ladder is: timed TTML when signed in, then the excerpt as unsynced
-- text, then an empty result. An empty result is not an error - the client
-- renders "no lyrics" for it, while an error would look like a broken plugin.
local models = require("am.models")
local transport = require("am.transport")

local M = {}

-- Extracts `begin="..."`/`end="..."` pairs out of a TTML span. The runtime has
-- no pattern captures, so attributes are located with plain search.
local function attribute(text, name)
  local marker = name .. "=\""
  local found = string.find(text, marker, 1, true)
  if found == nil then return nil end
  local start = found + string.len(marker)
  local index = start
  local length = string.len(text)
  while index <= length do
    if string.sub(index, index) == "\"" then break end
    index = index + 1
  end
  if index <= start then return nil end
  return string.sub(text, start, index - 1)
end

local function clock(value)
  local text = models.trim(value)
  if text == "" then return nil end
  local colon = string.find(text, ":", 1, true)
  if colon == nil then
    local seconds = tonumber(text)
    if seconds == nil then return nil end
    return math.floor(seconds * 1000)
  end
  local minutes = tonumber(string.sub(text, 1, colon - 1))
  local rest = string.sub(text, colon + 1)
  local dot = string.find(rest, ".", 1, true)
  local seconds_text = rest
  local fraction = "0"
  if dot ~= nil then
    seconds_text = string.sub(rest, 1, dot - 1)
    fraction = "0." .. string.sub(rest, dot + 1)
  end
  local seconds = tonumber(seconds_text)
  local part = tonumber(fraction)
  if minutes == nil or seconds == nil then return nil end
  if part == nil then part = 0 end
  return math.floor((minutes * 60 + seconds + part) * 1000)
end

local function unescape(text)
  local value = models.text(text)
  -- Only the entities a lyric line realistically carries.
  local pairs_list = {
    { "&amp;", "&" }, { "&lt;", "<" }, { "&gt;", ">" },
    { "&quot;", "\"" }, { "&apos;", "'" }, { "&#39;", "'" },
  }
  for index = 1, #pairs_list do
    local pair = pairs_list[index]
    local at = string.find(value, pair[1], 1, true)
    while at ~= nil do
      value = string.sub(value, 1, at - 1) .. pair[2] .. string.sub(value, at + string.len(pair[1]))
      at = string.find(value, pair[1], at + 1, true)
    end
  end
  return value
end

-- Splits a TTML document into timed lines. Both `<p>` blocks with a single
-- `begin` and blocks with per-span timing are handled: the first span's begin
-- becomes the line start, which is what the client needs to scroll.
function M.parse_ttml(ttml)
  local out = {}
  local text = models.text(ttml)
  if text == "" then return out end
  local at = 1
  while true do
    local open = string.find(text, "<p", at, true)
    if open == nil then break end
    local close = string.find(text, "</p>", open, true)
    if close == nil then break end
    local block = string.sub(text, open, close + 3)
    local start = clock(attribute(block, "begin"))
    -- Line text: everything between the first `>` and the closing tag, with
    -- nested `<span ...>` wrappers stripped by collecting span text.
    local body = block
    local pieces = {}
    local span_at = 1
    while true do
      local span_open = string.find(body, "<span", span_at, true)
      if span_open == nil then break end
      local span_head_end = string.find(body, ">", span_open, true)
      if span_head_end == nil then break end
      local span_close = string.find(body, "</span>", span_head_end, true)
      if span_close == nil then break end
      pieces[#pieces + 1] = string.sub(body, span_head_end + 1, span_close - 1)
      span_at = span_close + 7
    end
    local line_text = ""
    if #pieces > 0 then
      line_text = table.concat(pieces, "")
    else
      local body_start = string.find(body, ">", 1, true)
      if body_start ~= nil then
        line_text = string.sub(body, body_start + 1, string.len(body) - 4)
      end
    end
    line_text = unescape(line_text)
    line_text = models.trim(line_text)
    if line_text ~= "" then
      out[#out + 1] = { text = line_text, startMs = start }
    end
    at = close + 4
  end
  return out
end

-- Turns a `{text, startMs}` list into LRC. Lines without a timestamp are
-- emitted without one, which the client renders as an unsynced paragraph.
function M.to_lrc(lines)
  local out = {}
  local rows = models.list(lines)
  for index = 1, #rows do
    local row = rows[index]
    if type(row) == "table" then
      local text = models.text(row.text)
      if text ~= "" then
        local start = tonumber(row.startMs)
        if start ~= nil then
          out[#out + 1] = models.lrc_time(start) .. text
        else
          out[#out + 1] = text
        end
      end
    end
  end
  return table.concat(out, "\n")
end

-- A TTML body can also arrive as a bare string in `attributes.ttml`.
function M.from_ttml(ttml)
  local lines = M.parse_ttml(ttml)
  if #lines == 0 then return nil end
  local synced = false
  for index = 1, #lines do
    if lines[index].startMs ~= nil then synced = true break end
  end
  return {
    lines = lines,
    lrc = M.to_lrc(lines),
    synced = synced
  }
end

-- Splits a plain paragraph into unsynced lines so the client has something to
-- lay out. Sentences are cut on newlines only; the excerpt already arrives as
-- a few sentences and guessing line breaks would misrepresent the song.
local function from_text(text)
  local out = {}
  local source = models.text(text)
  if source == "" then return out end
  local start = 1
  local length = string.len(source)
  for index = 1, length do
    local byte = string.byte(source, index)
    if byte == 10 then
      local line = models.trim(string.sub(source, start, index - 1))
      if line ~= "" then out[#out + 1] = { text = line } end
      start = index + 1
    end
  end
  local tail = models.trim(string.sub(source, start))
  if tail ~= "" then out[#out + 1] = { text = tail } end
  return out
end

-- The `lyrics` operation. The host expects a list of lyric documents, not a
-- single one, and an empty list is what it caches as "no lyrics".
function M.lyrics(id)
  local key = models.text(id)
  if key == "" then return {} end

  -- Timed lyrics need the listener's own token.
  if transport.signed_in() then
    local ok, body = pcall(transport.catalog, "/songs/" .. key .. "/lyrics", {
      extend = "ttmlLocalizations",
    })
    if ok and type(body) == "table" then
      local row = models.list(body.data)[1]
      if type(row) == "table" then
        local attributes = type(row.attributes) == "table" and row.attributes or {}
        local parsed = M.from_ttml(attributes.ttml)
        if parsed == nil then parsed = M.from_ttml(attributes.syllable) end
        if parsed ~= nil then return { parsed } end
      end
    end
  end

  -- Anonymous fallback: the excerpt, as unsynced text.
  local ok, body = pcall(transport.catalog, "/songs/" .. key, { extend = "lyricsExcerpt" })
  if ok and type(body) == "table" then
    local row = models.list(body.data)[1]
    if type(row) == "table" then
      local attributes = type(row.attributes) == "table" and row.attributes or {}
      local excerpt = models.text(attributes.lyricsExcerpt)
      local lines = from_text(excerpt)
      if #lines > 0 then
        return { { synced = false, lines = lines, lrc = M.to_lrc(lines), excerpt = true } }
      end
    end
  end

  return {}
end

return M
