-- The listener's own library and favourites.
--
-- Everything here needs `media-user-token`; without it amp-api answers 403
-- with `code 40301`, which `transport` maps to the plugin's "credential
-- rejected" code so `session` can drop a stale paste instead of looping.
local models = require("am.models")
local transport = require("am.transport")

local M = {}

local function page_size(limit, fallback)
  local value = models.number(limit, fallback or 50)
  if value <= 0 then value = fallback or 50 end
  if value > 100 then value = 100 end
  return value
end

local function page_offset(offset)
  local value = models.number(offset, 0)
  if value < 0 then value = 0 end
  return value
end

local function page(rows, limit, offset, next_link, total)
  local has_more = false
  if next_link ~= nil and models.text(next_link) ~= "" then has_more = true end
  return {
    items = rows,
    offset = offset,
    limit = limit,
    total = models.number(total, offset + #rows + (has_more and 1 or 0)),
    hasMore = has_more,
  }
end

-- Library playlists. Apple's "favourites" is not a playlist: pinned items live
-- behind `/v1/me/library/pins`, and the client's single favourite list is
-- expressed through ratings. So the list is returned as-is and `isFavorites`
-- stays false; `favorites()` below is the real favourite surface.
function M.playlists(limit, offset)
  local take = page_size(limit, 50)
  local skip = page_offset(offset)
  local ok, response = pcall(transport.library, "/library/playlists", { limit = take, offset = skip })
  if not ok then
    -- A signed-out listener has no library; an empty list is the honest answer
    -- and keeps the sidebar from showing an error.
    if string.find(tostring(response), "Gateway code 40", 1, true) ~= nil then
      return page({}, take, skip, nil, 0)
    end
    error(response, 0)
  end
  return page(models.map_rows(models.list(response.data), models.playlist), take, skip, response.next)
end

function M.playlist_songs(id, limit, offset)
  local key = models.text(id)
  if key == "" then return page({}, page_size(limit, 50), 0, nil, 0) end
  local take = page_size(limit, 50)
  local skip = page_offset(offset)
  local ok, response = pcall(transport.library, "/library/playlists/" .. key .. "/tracks",
    { limit = take, offset = skip })
  if not ok then
    if string.find(tostring(response), "Gateway code 40", 1, true) ~= nil then
      return page({}, take, skip, nil, 0)
    end
    error(response, 0)
  end
  return page(models.map_rows(models.list(response.data), models.song), take, skip, response.next)
end

function M.albums(limit, offset)
  local take = page_size(limit, 50)
  local skip = page_offset(offset)
  local ok, response = pcall(transport.library, "/library/albums", { limit = take, offset = skip })
  if not ok then return page({}, take, skip, nil, 0) end
  return page(models.map_rows(models.list(response.data), models.album), take, skip, response.next)
end

function M.songs(limit, offset)
  local take = page_size(limit, 50)
  local skip = page_offset(offset)
  local ok, response = pcall(transport.library, "/library/songs", { limit = take, offset = skip })
  if not ok then return page({}, take, skip, nil, 0) end
  return page(models.map_rows(models.list(response.data), models.song), take, skip, response.next)
end

-- Favourites are ratings with value 1. The list is read from the ratings
-- collection, which is what the client's "liked songs" list maps onto.
function M.favorites(limit, offset)
  local take = page_size(limit, 50)
  local skip = page_offset(offset)
  local ok, response = pcall(transport.library, "/ratings/songs",
    { limit = take, offset = skip, sort = "dateAdded" })
  if not ok then return page({}, take, skip, nil, 0) end
  local rows = models.list(response.data)
  local songs = {}
  for index = 1, #rows do
    local row = rows[index]
    if type(row) == "table" then
      -- A rating row references its song, either inline or by relationship.
      local relationships = type(row.relationships) == "table" and row.relationships or {}
      local referenced = relationships.song
      local nested = nil
      if type(referenced) == "table" then
        nested = models.list(referenced.data)[1]
      end
      if type(nested) == "table" then
        songs[#songs + 1] = models.song(nested)
      elseif models.text(row.type) == "songs" then
        songs[#songs + 1] = models.song(row)
      end
    end
  end
  return page(songs, take, skip, response.next)
end

-- Sets or clears a rating. `value` 1 likes, -1 dislikes, 0 clears.
function M.set_favorite(id, favorite)
  local key = models.text(id)
  if key == "" then return false end
  local wanted = favorite ~= false
  local method = wanted and "PUT" or "DELETE"
  local body = nil
  if wanted then
    body = { type = "rating", attributes = { value = 1 } }
  end
  local ok = pcall(transport.request, {
    path = "/v1/me/ratings/songs/" .. key,
    method = method,
    body = body,
    user = true,
  })
  return ok
end

function M.is_favorite(id)
  local key = models.text(id)
  if key == "" then return false end
  local ok, response = pcall(transport.request, {
    path = "/v1/me/ratings/songs/" .. key,
    query = {},
    user = true,
  })
  if not ok then return false end
  local row = models.list(response.data)[1]
  if type(row) ~= "table" then return false end
  local attributes = type(row.attributes) == "table" and row.attributes or {}
  return models.number(attributes.value, 0) == 1
end

-- Adds tracks to a library playlist. `ids` are catalogue song ids.
function M.add_to_playlist(playlist_id, ids)
  local key = models.text(playlist_id)
  local list = models.list(ids)
  if key == "" or #list == 0 then return false end
  local body = {}
  for index = 1, #list do
    body[#body + 1] = { id = models.text(list[index]), type = "songs" }
  end
  local ok = pcall(transport.request, {
    path = "/v1/me/library/playlists/" .. key .. "/tracks",
    method = "POST",
    body = { data = body },
    user = true,
  })
  return ok
end

-- Creates a library playlist from catalogue song ids.
function M.create_playlist(name, ids)
  local title = models.trim(name)
  if title == "" then return nil end
  local body = {
    attributes = { name = title },
    relationships = {},
  }
  local list = models.list(ids)
  if #list > 0 then
    local tracks = {}
    for index = 1, #list do
      tracks[#tracks + 1] = { id = models.text(list[index]), type = "songs" }
    end
    body.relationships.tracks = { data = tracks }
  end
  local ok, response = pcall(transport.request, {
    path = "/v1/me/library/playlists",
    method = "POST",
    body = body,
    user = true,
  })
  if not ok then return nil end
  local row = models.list(response.data)[1]
  if type(row) ~= "table" then return nil end
  return models.playlist(row)
end

-- Recently played tracks, used by the home shelf when signed in.
function M.recent(limit, offset)
  local take = page_size(limit, 25)
  local skip = page_offset(offset)
  local ok, response = pcall(transport.request, {
    path = "/v1/me/recent/played/tracks",
    query = { limit = take, offset = skip },
    user = true,
  })
  if not ok then return page({}, take, skip, nil, 0) end
  return page(models.map_rows(models.list(response.data), models.song), take, skip, response.next)
end

return M
