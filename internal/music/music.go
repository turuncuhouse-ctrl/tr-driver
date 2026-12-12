// Package music is the music player on top of the shared folder ("Ortak
// Paylaşım"): it finds audio files the caller may read, streams them with HTTP
// Range support, and keeps each user's favourites and playlists.
//
// It owns no files. Every request goes through the shared space's permission
// check, so a folder a user cannot see in the shared space never shows up
// here either — not in the library, not in favourites, not in playlists.
package music

import (
	"context"
	"errors"
	"os"
	"path"
	"sort"
	"strings"
	"time"
	"unicode/utf8"

	"necipdrive/internal/sharedspace"
)

// Limits keep one request from walking or returning an unbounded amount.
const (
	maxScanFolders     = 5000
	maxScanTracks      = 20000
	maxScanDepth       = 24
	maxPlaylists       = 500
	maxPlaylistItems   = 5000
	maxItemsPerRequest = 1000
	maxPlaylistName    = 100
)

var (
	ErrNotFound    = errors.New("bulunamadı")
	ErrNotAudio    = errors.New("bu dosya desteklenen bir ses dosyası değil")
	ErrInvalidName = errors.New("geçersiz çalma listesi adı")
	ErrInvalid     = errors.New("geçersiz istek")
	ErrLimit       = errors.New("çalma listesi sınırına ulaşıldı")
)

// audioTypes maps the supported extensions to the Content-Type they are
// streamed with.
var audioTypes = map[string]string{
	".mp3":  "audio/mpeg",
	".flac": "audio/flac",
	".m4a":  "audio/mp4",
	".aac":  "audio/aac",
	".ogg":  "audio/ogg",
	".opus": "audio/opus",
	".wav":  "audio/wav",
}

// AudioType returns the streaming Content-Type for name, or "" when the file
// is not a supported audio file. Extensions are matched case-insensitively.
func AudioType(name string) string {
	return audioTypes[strings.ToLower(path.Ext(name))]
}

// skipName reports names the library never shows: unfinished torrent content
// (".part") and the shared space's internal directory.
func skipName(name string) bool {
	lower := strings.ToLower(name)
	return strings.HasSuffix(lower, ".part") || lower == strings.ToLower(sharedspace.InternalDir)
}

// skipPath reports whether any component of rel is skipped.
func skipPath(rel string) bool {
	for _, part := range strings.Split(rel, "/") {
		if skipName(part) {
			return true
		}
	}
	return false
}

// Shared is the part of the shared space the music library needs.
// *sharedspace.Service implements it.
type Shared interface {
	Reader(ctx context.Context, actor sharedspace.Actor) (*sharedspace.Reader, error)
	Open(ctx context.Context, actor sharedspace.Actor, rawPath string) (*os.File, os.FileInfo, error)
}

// Track is one audio file.
type Track struct {
	Path       string    `json:"path"`
	Name       string    `json:"name"`
	Title      string    `json:"title"`
	Folder     string    `json:"folder"`
	Size       int64     `json:"size"`
	Ext        string    `json:"ext"`
	ModifiedAt time.Time `json:"modifiedAt"`
	IsFavorite bool      `json:"isFavorite"`
	// Missing is set on saved favourites and playlist items whose file was
	// moved or deleted since.
	Missing bool `json:"missing,omitempty"`
}

// Folder is a folder of the library.
type Folder struct {
	Path string `json:"path"`
	Name string `json:"name"`
	// TrackCount is the number of audio files directly inside (recursive
	// listings only).
	TrackCount int `json:"trackCount"`
}

// Library is the answer to a library request.
type Library struct {
	Path      string   `json:"path"`
	Recursive bool     `json:"recursive"`
	Query     string   `json:"query,omitempty"`
	Folders   []Folder `json:"folders"`
	Tracks    []Track  `json:"tracks"`
	Truncated bool     `json:"truncated"`
}

// Service implements the music library.
type Service struct {
	shared Shared
	store  Store
}

func NewService(shared Shared, store Store) *Service {
	return &Service{shared: shared, store: store}
}

func titleOf(name string) string {
	ext := path.Ext(name)
	title := strings.TrimSpace(strings.TrimSuffix(name, ext))
	if title == "" {
		return name
	}
	return title
}

func trackFrom(rel string, info os.FileInfo) Track {
	name := path.Base(rel)
	folder := path.Dir(rel)
	if folder == "." {
		folder = ""
	}
	return Track{
		Path:       rel,
		Name:       name,
		Title:      titleOf(name),
		Folder:     folder,
		Size:       info.Size(),
		Ext:        strings.TrimPrefix(strings.ToLower(path.Ext(name)), "."),
		ModifiedAt: info.ModTime().UTC(),
	}
}

func trackFromEntry(e sharedspace.Entry) Track {
	name := e.Name
	folder := path.Dir(e.Path)
	if folder == "." {
		folder = ""
	}
	return Track{
		Path:       e.Path,
		Name:       name,
		Title:      titleOf(name),
		Folder:     folder,
		Size:       e.Size,
		Ext:        strings.TrimPrefix(strings.ToLower(path.Ext(name)), "."),
		ModifiedAt: e.ModifiedAt,
	}
}

func lowerContains(haystack, needle string) bool {
	return strings.Contains(strings.ToLower(haystack), needle)
}

// Library lists audio files and folders below rawPath. Without recursive it
// returns the folder's direct sub-folders and tracks; with recursive (or a
// query) it walks every folder below that the caller may see.
func (s *Service) Library(ctx context.Context, actor sharedspace.Actor, rawPath string, recursive bool, query string) (Library, error) {
	reader, err := s.shared.Reader(ctx, actor)
	if err != nil {
		return Library{}, err
	}
	rel, err := sharedspace.CleanRel(rawPath)
	if err != nil {
		return Library{}, err
	}
	if rel != "" && skipPath(rel) {
		return Library{}, ErrNotFound
	}
	query = strings.ToLower(strings.TrimSpace(query))
	if utf8.RuneCountInString(query) > 200 {
		return Library{}, ErrInvalid
	}
	if query != "" {
		recursive = true
	}
	out := Library{Path: rel, Recursive: recursive, Query: query, Folders: []Folder{}, Tracks: []Track{}}

	type pending struct {
		path  string
		depth int
	}
	queue := []pending{{path: rel}}
	visited := 0
	for len(queue) > 0 {
		cur := queue[0]
		queue = queue[1:]
		listing, err := reader.List(cur.path)
		if err != nil {
			if cur.path == rel {
				return Library{}, err
			}
			continue // vanished or no longer readable mid-walk
		}
		visited++
		count, matched := 0, 0
		for _, entry := range listing.Entries {
			if skipName(entry.Name) {
				continue
			}
			if entry.IsDir {
				if !recursive {
					out.Folders = append(out.Folders, Folder{Path: entry.Path, Name: entry.Name})
					continue
				}
				if cur.depth+1 > maxScanDepth || visited+len(queue) >= maxScanFolders {
					out.Truncated = true
					continue
				}
				queue = append(queue, pending{path: entry.Path, depth: cur.depth + 1})
				continue
			}
			if entry.Level == "none" || AudioType(entry.Name) == "" {
				continue
			}
			count++
			if query != "" && !lowerContains(entry.Path, query) {
				continue
			}
			matched++
			if len(out.Tracks) >= maxScanTracks {
				out.Truncated = true
				continue
			}
			out.Tracks = append(out.Tracks, trackFromEntry(entry))
		}
		// A recursive listing names only folders that hold music; with a
		// query, only those whose name or tracks match.
		if recursive && cur.path != "" && count > 0 && (query == "" || matched > 0 || lowerContains(cur.path, query)) {
			out.Folders = append(out.Folders, Folder{Path: cur.path, Name: path.Base(cur.path), TrackCount: count})
		}
	}
	if recursive {
		sort.Slice(out.Folders, func(i, j int) bool {
			return strings.ToLower(out.Folders[i].Path) < strings.ToLower(out.Folders[j].Path)
		})
		sort.SliceStable(out.Tracks, func(i, j int) bool {
			return strings.ToLower(out.Tracks[i].Path) < strings.ToLower(out.Tracks[j].Path)
		})
	}
	if err := s.markFavorites(ctx, actor, out.Tracks); err != nil {
		return Library{}, err
	}
	return out, nil
}

func (s *Service) markFavorites(ctx context.Context, actor sharedspace.Actor, tracks []Track) error {
	if len(tracks) == 0 {
		return nil
	}
	favs, err := s.store.FavoritePaths(ctx, actor.ID)
	if err != nil {
		return err
	}
	for i := range tracks {
		tracks[i].IsFavorite = favs[tracks[i].Path]
	}
	return nil
}

// Open returns an audio file for streaming. The caller must close it.
func (s *Service) Open(ctx context.Context, actor sharedspace.Actor, rawPath string) (*os.File, os.FileInfo, string, error) {
	rel, err := sharedspace.CleanRel(rawPath)
	if err != nil {
		return nil, nil, "", err
	}
	if rel == "" || skipPath(rel) {
		return nil, nil, "", ErrNotFound
	}
	contentType := AudioType(rel)
	if contentType == "" {
		return nil, nil, "", ErrNotAudio
	}
	file, info, err := s.shared.Open(ctx, actor, rel)
	if err != nil {
		return nil, nil, "", err
	}
	return file, info, contentType, nil
}

// resolve checks that the caller may read rawPath and that it is a supported
// audio file, returning its canonical path and info.
func resolve(reader *sharedspace.Reader, rawPath string) (string, os.FileInfo, error) {
	rel, err := sharedspace.CleanRel(rawPath)
	if err != nil {
		return "", nil, err
	}
	if rel == "" || skipPath(rel) {
		return "", nil, ErrNotFound
	}
	if AudioType(rel) == "" {
		return "", nil, ErrNotAudio
	}
	return reader.StatFile(rel)
}

// savedTrack turns a saved path into a track for the caller. ok is false when
// the caller may not read the path any more; such entries are hidden.
func savedTrack(reader *sharedspace.Reader, rel string, size int64) (Track, bool) {
	_, info, err := reader.StatFile(rel)
	switch {
	case err == nil:
		return trackFrom(rel, info), true
	case errors.Is(err, sharedspace.ErrForbidden), errors.Is(err, sharedspace.ErrInvalidPath):
		return Track{}, false
	default:
		name := path.Base(rel)
		folder := path.Dir(rel)
		if folder == "." {
			folder = ""
		}
		return Track{
			Path:    rel,
			Name:    name,
			Title:   titleOf(name),
			Folder:  folder,
			Size:    size,
			Ext:     strings.TrimPrefix(strings.ToLower(path.Ext(name)), "."),
			Missing: true,
		}, true
	}
}

// Favorites returns the caller's liked tracks, newest first. Tracks in folders
// the caller can no longer read are left out; moved or deleted files are
// returned with Missing set so the user can remove them.
func (s *Service) Favorites(ctx context.Context, actor sharedspace.Actor) ([]Track, error) {
	reader, err := s.shared.Reader(ctx, actor)
	if err != nil {
		return nil, err
	}
	saved, err := s.store.Favorites(ctx, actor.ID)
	if err != nil {
		return nil, err
	}
	out := make([]Track, 0, len(saved))
	for _, fav := range saved {
		track, ok := savedTrack(reader, fav.Path, fav.Size)
		if !ok {
			continue
		}
		track.IsFavorite = true
		out = append(out, track)
	}
	return out, nil
}

// AddFavorite likes a track the caller may read.
func (s *Service) AddFavorite(ctx context.Context, actor sharedspace.Actor, rawPath string) (Track, error) {
	reader, err := s.shared.Reader(ctx, actor)
	if err != nil {
		return Track{}, err
	}
	rel, info, err := resolve(reader, rawPath)
	if err != nil {
		return Track{}, err
	}
	if err := s.store.AddFavorite(ctx, actor.ID, rel, info.Size()); err != nil {
		return Track{}, err
	}
	track := trackFrom(rel, info)
	track.IsFavorite = true
	return track, nil
}

// RemoveFavorite unlikes a path. Removing one's own record needs no read
// permission, so stale entries can always be cleaned up.
func (s *Service) RemoveFavorite(ctx context.Context, actor sharedspace.Actor, rawPath string) error {
	rel, err := sharedspace.CleanRel(rawPath)
	if err != nil || rel == "" {
		return ErrInvalid
	}
	return s.store.RemoveFavorite(ctx, actor.ID, rel)
}

func cleanName(raw string) (string, error) {
	name := strings.TrimSpace(raw)
	if name == "" || utf8.RuneCountInString(name) > maxPlaylistName || !utf8.ValidString(name) {
		return "", ErrInvalidName
	}
	for _, r := range name {
		if r < 0x20 || r == 0x7f {
			return "", ErrInvalidName
		}
	}
	return name, nil
}

// Playlists returns the caller's playlists.
func (s *Service) Playlists(ctx context.Context, actor sharedspace.Actor) ([]Playlist, error) {
	return s.store.Playlists(ctx, actor.ID)
}

// CreatePlaylist makes a new empty playlist.
func (s *Service) CreatePlaylist(ctx context.Context, actor sharedspace.Actor, rawName string) (Playlist, error) {
	name, err := cleanName(rawName)
	if err != nil {
		return Playlist{}, err
	}
	return s.store.CreatePlaylist(ctx, actor.ID, name, maxPlaylists)
}

// RenamePlaylist changes a playlist's name.
func (s *Service) RenamePlaylist(ctx context.Context, actor sharedspace.Actor, id int64, rawName string) (Playlist, error) {
	name, err := cleanName(rawName)
	if err != nil {
		return Playlist{}, err
	}
	return s.store.RenamePlaylist(ctx, actor.ID, id, name)
}

// DeletePlaylist removes a playlist and its items.
func (s *Service) DeletePlaylist(ctx context.Context, actor sharedspace.Actor, id int64) error {
	return s.store.DeletePlaylist(ctx, actor.ID, id)
}

// PlaylistItem is a track in a playlist.
type PlaylistItem struct {
	ID       int64     `json:"id"`
	Position int       `json:"position"`
	AddedAt  time.Time `json:"addedAt"`
	Track    Track     `json:"track"`
}

// PlaylistDetail is a playlist with the items the caller may still read.
type PlaylistDetail struct {
	Playlist
	Items []PlaylistItem `json:"items"`
}

// Playlist returns one playlist with its items in order.
func (s *Service) Playlist(ctx context.Context, actor sharedspace.Actor, id int64) (PlaylistDetail, error) {
	reader, err := s.shared.Reader(ctx, actor)
	if err != nil {
		return PlaylistDetail{}, err
	}
	playlist, items, err := s.store.Playlist(ctx, actor.ID, id)
	if err != nil {
		return PlaylistDetail{}, err
	}
	favs, err := s.store.FavoritePaths(ctx, actor.ID)
	if err != nil {
		return PlaylistDetail{}, err
	}
	out := PlaylistDetail{Playlist: playlist, Items: make([]PlaylistItem, 0, len(items))}
	for _, item := range items {
		track, ok := savedTrack(reader, item.Path, item.Size)
		if !ok {
			continue
		}
		track.IsFavorite = favs[item.Path]
		out.Items = append(out.Items, PlaylistItem{ID: item.ID, Position: item.Position, AddedAt: item.AddedAt, Track: track})
	}
	return out, nil
}

// AddResult reports what AddItems did.
type AddResult struct {
	Added   int `json:"added"`
	Skipped int `json:"skipped"`
}

// AddItems appends tracks to a playlist. A single path that cannot be added
// is an error; in a batch (a whole folder) unusable paths are skipped.
func (s *Service) AddItems(ctx context.Context, actor sharedspace.Actor, id int64, paths []string) (AddResult, error) {
	if len(paths) == 0 || len(paths) > maxItemsPerRequest {
		return AddResult{}, ErrInvalid
	}
	if _, _, err := s.store.Playlist(ctx, actor.ID, id); err != nil {
		return AddResult{}, err
	}
	reader, err := s.shared.Reader(ctx, actor)
	if err != nil {
		return AddResult{}, err
	}
	inputs := make([]ItemInput, 0, len(paths))
	result := AddResult{}
	for _, raw := range paths {
		rel, info, err := resolve(reader, raw)
		if err != nil {
			if len(paths) == 1 {
				return AddResult{}, err
			}
			result.Skipped++
			continue
		}
		inputs = append(inputs, ItemInput{Path: rel, Size: info.Size()})
	}
	if len(inputs) == 0 {
		return result, nil
	}
	added, err := s.store.AddItems(ctx, actor.ID, id, inputs, maxPlaylistItems)
	if err != nil {
		return AddResult{}, err
	}
	result.Added = added
	return result, nil
}

// RemoveItem removes one item by id.
func (s *Service) RemoveItem(ctx context.Context, actor sharedspace.Actor, id, itemID int64) error {
	return s.store.RemoveItem(ctx, actor.ID, id, itemID)
}

// RemoveItemsByPath removes every occurrence of a path from a playlist.
func (s *Service) RemoveItemsByPath(ctx context.Context, actor sharedspace.Actor, id int64, rawPath string) error {
	rel, err := sharedspace.CleanRel(rawPath)
	if err != nil || rel == "" {
		return ErrInvalid
	}
	return s.store.RemoveItemsByPath(ctx, actor.ID, id, rel)
}

// Reorder puts the listed items first, in the given order; items not listed
// (for example ones the caller can no longer see) keep their relative order
// after them.
func (s *Service) Reorder(ctx context.Context, actor sharedspace.Actor, id int64, itemIDs []int64) error {
	if len(itemIDs) == 0 || len(itemIDs) > maxPlaylistItems {
		return ErrInvalid
	}
	seen := make(map[int64]bool, len(itemIDs))
	for _, itemID := range itemIDs {
		if seen[itemID] {
			return ErrInvalid
		}
		seen[itemID] = true
	}
	return s.store.Reorder(ctx, actor.ID, id, itemIDs)
}
