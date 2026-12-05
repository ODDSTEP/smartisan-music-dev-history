-- Catalogue reads: search, albums, artists, playlists, charts, songs.
--
-- amp-api decorates every collection with `{href, next, data}`; `next` is a
-- full path the caller follows for the following page. Everything below turns
-- that into the `{items, total, hasMore}` shape the client pages with, so the
-- caller never sees an amp-api envelope.
--
-- Two shapes differ and both are load-bearing:
--   search       `results.<type>` is an object `{href, next, data}`
--   charts       `results.<type>` is an ARRAY of chart containers
-- and the page-size ceilings differ per endpoint, which is why the limits are
-- applied per call rather than in one helper.
local models = require("am.models")
local transport = require("am.transport")

local M = {}

-- `/search` refuses `limit` above 50 with `400 "...less than or equal to 50"`.
local SEARCH_LIMIT = 50
-- Catalogue `/tracks` endpoints accept up to 100 and silently truncate above.
local TRACK_LIMIT = 100
-- `/artists/{id}/songs` is stricter than everything else: above 20 it answers
-- `400 40005 "Value must be an integer less than or equal to 20"`.
local ARTIST_SONG_LIMIT = 20

local function clamp(value, fallback, maximum)
  local sized = models.number(value, fallback)
  if sized <= 0 then sized = fallback end
  if sized > maximum then sized = maximum end
  return sized
end

local function page_size(limit, fallback)
  return clamp(limit, fallback or 25, SEARCH_LIMIT)
end

local function track_page_size(limit, fallback)
  return clamp(limit, fallback or 50, TRACK_LIMIT)
end

local function page_offset(offset)
  local value = models.number(offset, 0)
  if value < 0 then value = 0 end
  return value
end

-- Wraps a mapped row list into the paging envelope the client expects.
-- `hasMore` is derived from the service's own `next` link plus a short page,
-- because amp-api reports a total only on some collections.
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

-- ---------------------------------------------------------------------------
-- Search
-- ---------------------------------------------------------------------------

-- The client asks for one flat song list per operation, so search runs the
-- mixed query and returns the requested relationship only.
function M.search(query, limit, offset, kind)
  local term = models.trim(query)
  if term == "" then return page({}, page_size(limit, 25), 0, nil, 0) end
  local take = page_size(limit, 25)
  local skip = page_offset(offset)
  local response = transport.catalog("/search", {
    term = term,
    types = "songs,albums,artists,playlists",
    limit = take,
    offset = skip,
  })
  local results = type(response.results) == "table" and response.results or {}

  local function rows_of(name)
    local group = results[name]
    if type(group) ~= "table" then return {}, nil end
    return models.list(group.data), group.next
  end

  if kind == "albums" then
    local raw, next_link = rows_of("albums")
    return page(models.map_rows(raw, models.album), take, skip, next_link)
  end
  if kind == "artists" then
    local raw, next_link = rows_of("artists")
    return page(models.map_rows(raw, models.artist), take, skip, next_link)
  end
  if kind == "playlists" then
    local raw, next_link = rows_of("playlists")
    return page(models.map_rows(raw, models.playlist), take, skip, next_link)
  end

  local raw, next_link = rows_of("songs")
  return page(models.map_rows(raw, models.song), take, skip, next_link)
end

-- The host's `search` operation wants all four shelves at once.
function M.search_all(query, limit, offset)
  local term = models.trim(query)
  local take = page_size(limit, 25)
  local skip = page_offset(offset)
  if term == "" then
    return { tracks = page({}, take, 0, nil, 0), albums = page({}, take, 0, nil, 0),
      artists = page({}, take, 0, nil, 0), playlists = page({}, take, 0, nil, 0) }
  end
  local response = transport.catalog("/search", {
    term = term,
    types = "songs,albums,artists,playlists",
    limit = take,
    offset = skip,
  })
  local results = type(response.results) == "table" and response.results or {}
  local function shelf(name, mapper)
    local group = results[name]
    if type(group) ~= "table" then return page({}, take, skip, nil, 0) end
    return page(models.map_rows(group.data, mapper), take, skip, group.next)
  end
  return {
    tracks = shelf("songs", models.song),
    albums = shelf("albums", models.album),
    artists = shelf("artists", models.artist),
    playlists = shelf("playlists", models.playlist),
  }
end

function M.suggestions(query)
  local term = models.trim(query)
  if term == "" then return {} end
  local ok, response = pcall(transport.catalog, "/search/suggestions", { term = term, kinds = "terms,topResults", types = "songs,albums,artists,playlists" })
  if not ok then return {} end
  local out = {}
  local groups = type(response.results) == "table" and response.results or {}
  for name, group in pairs(groups) do
    if type(group) == "table" and type(group.data) == "table" then
      for index = 1, #group.data do
        local row = group.data[index]
        if type(row) == "table" then
          local label = models.text((row.attributes or {}).name)
          if label == "" then label = models.text(row.term) end
          if label ~= "" then out[#out + 1] = label end
        end
      end
    end
  end
  return out
end

-- ---------------------------------------------------------------------------
-- Songs, albums, artists
-- ---------------------------------------------------------------------------

function M.song(id)
  local key = models.text(id)
  if key == "" then return nil end
  local response = transport.catalog("/songs/" .. key, { extend = "extendedAssetUrls", include = "artists,albums" })
  local row = models.list(response.data)[1]
  if type(row) ~= "table" then return nil end
  return models.song(row)
end

function M.songs(ids)
  local list = models.list(ids)
  if #list == 0 then return {} end
  local parts = {}
  for index = 1, #list do parts[#parts + 1] = host.url_encode(models.text(list[index])) end
  local response = transport.catalog("/songs", {
    ids = table.concat(parts, ","),
    extend = "extendedAssetUrls",
  })
  return models.map_rows(models.list(response.data), models.song)
end

function M.album(id, limit, offset)
  local key = models.text(id)
  if key == "" then return nil end
  local take = track_page_size(limit, 50)
  local skip = page_offset(offset)
  local response = transport.catalog("/albums/" .. key, {
    include = "tracks,artists",
    ["limit[tracks]"] = take,
    ["offset[tracks]"] = skip,
  })
  local row = models.list(response.data)[1]
  if type(row) ~= "table" then return nil end
  return models.album(row)
end

function M.album_tracks(id, limit, offset)
  local key = models.text(id)
  if key == "" then return page({}, track_page_size(limit, 50), 0, nil, 0) end
  local take = track_page_size(limit, 50)
  local skip = page_offset(offset)
  local response = transport.catalog("/albums/" .. key .. "/tracks", { limit = take, offset = skip })
  return page(models.map_rows(models.list(response.data), models.song), take, skip, response.next)
end

function M.artist(id, limit, offset)
  local key = models.text(id)
  if key == "" then return nil end
  local take = page_size(limit, 25)
  local skip = page_offset(offset)
  -- `/artists/{id}` takes no `limit`/`offset`; passing them is rejected with
  -- `400 40005 Invalid Parameter Value`.
  local response = transport.catalog("/artists/" .. key, {})
  local row = models.list(response.data)[1]
  if type(row) ~= "table" then return nil end
  local artist = models.artist(row)
  local ok, albums = pcall(transport.catalog, "/artists/" .. key .. "/albums",
    { limit = take, offset = skip })
  if ok then
    artist.albums = models.map_rows(models.list(albums.data), models.album)
  else
    artist.albums = {}
  end
  return artist
end

function M.artist_songs(id, limit, offset)
  local key = models.text(id)
  local take = clamp(limit, 20, ARTIST_SONG_LIMIT)
  if key == "" then return page({}, take, 0, nil, 0) end
  local skip = page_offset(offset)
  local ok, response = pcall(transport.catalog, "/artists/" .. key .. "/songs",
    { limit = take, offset = skip })
  if not ok then
    if string.find(tostring(response), "Gateway code 70", 1, true) ~= nil then
      return page({}, take, skip, nil, skip)
    end
    error(response, 0)
  end
  return page(models.map_rows(models.list(response.data), models.song), take, skip, response.next)
end

function M.artist_albums(id, limit, offset)
  local key = models.text(id)
  if key == "" then return page({}, page_size(limit, 25), 0, nil, 0) end
  local take = page_size(limit, 25)
  local skip = page_offset(offset)
  local response = transport.catalog("/artists/" .. key .. "/albums", { limit = take, offset = skip })
  return page(models.map_rows(models.list(response.data), models.album), take, skip, response.next)
end

-- ---------------------------------------------------------------------------
-- Playlists and charts
-- ---------------------------------------------------------------------------

function M.playlist(id)
  local key = models.text(id)
  if key == "" then return nil end
  local response = transport.catalog("/playlists/" .. key, { include = "curator" })
  local row = models.list(response.data)[1]
  if type(row) ~= "table" then return nil end
  return models.playlist(row)
end

function M.playlist_songs(id, limit, offset)
  local key = models.text(id)
  if key == "" then return page({}, track_page_size(limit, 50), 0, nil, 0) end
  local take = track_page_size(limit, 50)
  local skip = page_offset(offset)
  -- The `/tracks` endpoint answers a flat `data` array with its own `next`, not
  -- a `relationships.tracks` envelope; only `?include=tracks` uses the latter.
  local ok, response = pcall(transport.catalog, "/playlists/" .. key .. "/tracks",
    { limit = take, offset = skip })
  if not ok then
    -- Paging a catalogue playlist past its end answers `404 code 40403`. That is
    -- the normal terminus of a listing, not a failure.
    if string.find(tostring(response), "Gateway code 70", 1, true) ~= nil then
      return page({}, take, skip, nil, skip)
    end
    error(response, 0)
  end
  return page(models.map_rows(models.list(response.data), models.song), take, skip, response.next)
end

-- Charts answer `results.<type>` as an ARRAY of containers:
--   [{chart, name, orderId, data:[...], next}]
-- so every group has to be walked as a list, unlike search's object shape.
local function chart_groups(results, name)
  local group = results[name]
  if type(group) ~= "table" then return {} end
  -- Defensive: accept both the array form and a single container object.
  if type(group[1]) == "table" or #group > 0 then return group end
  if type(group.data) == "table" then return { group } end
  return {}
end

-- Chart containers become playlists the client can open. A container's own
-- tracks live in its `data`, which `chart_songs` maps.
function M.charts(limit)
  local take = clamp(limit, 10, 200)
  local response = transport.catalog("/charts", { types = "songs,albums,playlists", limit = take })
  local results = type(response.results) == "table" and response.results or {}
  local out = {}
  local function absorb(name, kind)
    local groups = chart_groups(results, name)
    for index = 1, #groups do
      local group = groups[index]
      if type(group) == "table" then
        local rows = models.list(group.data)
        local label = models.text(group.name)
        if label == "" then label = models.text(group.chart) end
        if label == "" then label = name end
        out[#out + 1] = {
          -- The container has no catalogue id; the kind plus its position is
          -- the handle `chart_songs` reads back.
          id = "chart:" .. name .. ":" .. tostring(index),
          name = label,
          description = "",
          coverUrl = models.cover(((rows[1] or {}).attributes or {}).artwork, 640),
          songCount = #rows,
          writable = false,
          isFavorites = false,
          chart = true,
          chartKind = name,
        }
      end
    end
  end
  absorb("playlists")
  absorb("albums")
  absorb("songs")
  return out
end

-- Chart tracks for one container index, read straight out of the chart payload.
function M.chart_songs(kind, limit, offset)
  local take = clamp(limit, 50, 200)
  local skip = page_offset(offset)
  local name = models.text(kind)
  if name == "" then name = "songs" end
  local response = transport.catalog("/charts", { types = name, limit = take })
  local results = type(response.results) == "table" and response.results or {}
  local groups = chart_groups(results, name)
  local group = groups[1]
  if type(group) ~= "table" then return page({}, take, skip, nil, 0) end
  local rows = models.window(models.list(group.data), take, skip)
  return page(models.map_rows(rows, models.song), take, skip, group.next)
end

-- ---------------------------------------------------------------------------
-- Genres / editorial
-- ---------------------------------------------------------------------------

-- Genre rows. The caller treats this as a list, and an empty Lua table would
-- cross the bridge as an empty map instead, so a storefront with no genres
-- answers one placeholder row rather than nothing.
function M.genres()
  local ok, response = pcall(transport.catalog, "/genres", {})
  local out = {}
  if ok and type(response) == "table" then
    out = models.map_rows(models.list(response.data), function(row)
      local attributes = type(row.attributes) == "table" and row.attributes or {}
      return { id = models.text(row.id), name = models.text(attributes.name) }
    end)
  end
  if #out == 0 then
    out[1] = { id = "", name = "All" }
  end
  return out
end

return M
