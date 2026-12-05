-- Playback sources.
--
-- This is the part of Apple Music a third-party player cannot fully reach, and
-- the reason is DRM rather than authentication. A song detail request with
-- `extend=extendedAssetUrls` answers these fields:
--
--   enhancedHls        an .m3u8 whose `#EXT-X-SESSION-DATA` names
--                      `METHOD:"SAMPLE-AES"` and a `skd://` key URI, i.e.
--                      FairPlay. Every segment is encrypted.
--   lightweight        an `.m4p` that downloads without any credential, but
--   lightweightPlus    its `moov` carries `sinf`/`schm` with scheme `itun`
--   plus               and its media data is encrypted. Same FairPlay key.
--   superLightweight
--
-- Only `attributes.previews[0].url` is unencrypted: a plain AAC MP4 with no
-- `sinf`, no `pssh`, and 90 seconds of audio. That is what this module hands
-- to the player. Anything else would look like a playable URL and then fail
-- inside the decoder, so the other assets are deliberately not returned.
local config = require("am.config")
local models = require("am.models")
local transport = require("am.transport")

local M = {}

-- Reads the full attributes block for one song, including the asset URLs.
function M.detail(id)
  local key = models.text(id)
  if key == "" then return nil end
  local response = transport.catalog("/songs/" .. key, {
    extend = "extendedAssetUrls",
    include = "artists,albums",
  })
  local row = models.list(response.data)[1]
  if type(row) ~= "table" then return nil end
  return row
end

-- The preview URL for a song, or nil when the catalogue has none.
function M.preview(id)
  local row = M.detail(id)
  if row == nil then return nil end
  local attributes = type(row.attributes) == "table" and row.attributes or {}
  local previews = models.list(attributes.previews)
  local first = previews[1]
  if type(first) ~= "table" then return nil end
  local url = models.https(first.url)
  if url == nil then return nil end
  return {
    url = url,
    durationMs = config.preview_seconds * 1000,
    bitRate = 256000,
  }
end

-- Returns the description of everything the service will hand out for a song.
-- Kept for diagnostics: the host never plays these, but a listener who asks
-- "why only 90 seconds" deserves the real answer.
function M.assets(id)
  local row = M.detail(id)
  if row == nil then return {} end
  local attributes = type(row.attributes) == "table" and row.attributes or {}
  local extended = type(attributes.extendedAssetUrls) == "table" and attributes.extendedAssetUrls or {}
  local out = {}
  for _, name in ipairs({ "enhancedHls", "lightweight", "lightweightPlus", "plus", "superLightweight" }) do
    local url = extended[name]
    if type(url) == "string" and url ~= "" then
      out[#out + 1] = {
        kind = name,
        url = models.https(url),
        encrypted = true,
        playable = false,
      }
    end
  end
  local previews = models.list(attributes.previews)
  for index = 1, #previews do
    local row_preview = previews[index]
    if type(row_preview) == "table" then
      out[#out + 1] = {
        kind = "preview" .. tostring(index),
        url = models.https(row_preview.url),
        encrypted = false,
        playable = true,
      }
    end
  end
  return out
end

-- The `stream` operation. Returns the client's stream model, or an error table
-- shaped for the dispatcher (`code 70` = this track cannot be played at the
-- requested quality right now).
function M.stream(id, quality)
  local key = models.text(id)
  if key == "" then return { error = { code = 70 } } end

  local mode = models.text(quality)
  if mode == "assets" then
    -- Diagnostics request: describe what exists without promising playback.
    local rows = M.assets(key)
    if #rows == 0 then return { error = { code = 70 } } end
    return { assets = rows, playable = false }
  end

  local source = M.preview(key)
  if source == nil then return { error = { code = 70 } } end

  return {
    url = source.url,
    contentType = config.preview_mime,
    suffix = config.preview_suffix,
    bitRate = source.bitRate,
    durationMs = source.durationMs,
    preview = true,
    -- The host must not cache a signed preview URL past the operation: it is
    -- scoped to the requester and expires.
    headers = nil,
  }
end

return M
