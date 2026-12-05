-- Home shelves.
--
-- Apple exposes no single "home feed" document the way NetEase does, so the
-- feed is assembled from the pieces that are public: charts, editorial
-- playlists and the storefront's own featured containers. Signed-in listeners
-- additionally get their recent tracks.
local catalog = require("am.catalog")
local library = require("am.library")
local models = require("am.models")
local transport = require("am.transport")

local M = {}

-- Chart songs, used as the featured shelf.
--
-- `results.<type>` in a charts answer is an ARRAY of containers
-- (`[{chart, name, orderId, data:[...]}]`), not the `{href,next,data}` object
-- search uses, so the rows live one level deeper than it looks.
local function top_songs(limit)
  local ok, response = pcall(transport.catalog, "/charts", { types = "songs", limit = limit })
  if not ok or type(response) ~= "table" then return {} end
  local results = type(response.results) == "table" and response.results or {}
  local groups = results.songs
  if type(groups) ~= "table" then return {} end
  local rows = {}
  -- Accept both the array form and a single container object.
  if #groups > 0 then
    for index = 1, #groups do
      local group = groups[index]
      if type(group) == "table" then
        local data = models.list(group.data)
        for row = 1, #data do rows[#rows + 1] = data[row] end
      end
    end
  elseif type(groups.data) == "table" then
    rows = models.list(groups.data)
  end
  return models.map_rows(rows, models.song)
end

local function top_playlists(limit)
  return catalog.charts(limit)
end

function M.home_feed()
  local playlists = top_playlists(10)
  local songs = top_songs(20)
  local feed = {
    featured = playlists,
    featuredSongs = songs,
    quick = playlists,
    daily = songs,
    recommended = songs,
    playlists = playlists,
    albums = {},
    editorialPlaylists = playlists,
  }

  -- Signed-in shelves. Each is best effort: a rejected token must not empty
  -- the whole feed. An empty shelf keeps the anonymous rows above, because the
  -- host reads a missing or empty shelf as "nothing to show here".
  if transport.signed_in() then
    local ok_recent, recent = pcall(library.recent, 20, 0)
    if ok_recent and type(recent) == "table" then
      local items = models.list(recent.items)
      if #items > 0 then feed.daily = items end
    end
    local ok_playlists, playlists_page = pcall(library.playlists, 20, 0)
    if ok_playlists and type(playlists_page) == "table" then
      local items = models.list(playlists_page.items)
      if #items > 0 then feed.featured = items end
    end
  end

  return feed
end

-- Recommendations without a personalisation endpoint: the storefront's own
-- chart is the closest honest analogue, and it needs no account.
function M.recommendations(limit)
  local take = models.number(limit, 25)
  if take <= 0 then take = 25 end
  if take > 100 then take = 100 end
  return top_songs(take)
end

return M
