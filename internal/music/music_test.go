package music

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"testing"
	"time"

	"necipdrive/internal/auth"
	"necipdrive/internal/domain"
	"necipdrive/internal/sharedspace"
)

// grantStore answers the grant questions the shared space asks while listing
// and opening files; the rest of sharedspace.Store is not used by music.
type grantStore struct {
	sharedspace.Store
	grants map[string][]sharedspace.UserGrant
}

func (g grantStore) UserGrants(_ context.Context, userID string) ([]sharedspace.UserGrant, error) {
	return g.grants[userID], nil
}

func (g grantStore) UserRole(context.Context, string) (string, error) { return "user", nil }

// memStore is an in-memory Store with the same semantics as PostgresStore.
type memStore struct {
	mu        sync.Mutex
	favs      map[string]map[string]SavedFavorite
	playlists map[int64]*memPlaylist
	nextID    int64
}

type memPlaylist struct {
	owner string
	p     Playlist
	items []SavedItem
}

func newMemStore() *memStore {
	return &memStore{favs: map[string]map[string]SavedFavorite{}, playlists: map[int64]*memPlaylist{}}
}

func (m *memStore) id() int64 { m.nextID++; return m.nextID }

func (m *memStore) Favorites(_ context.Context, userID string) ([]SavedFavorite, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	out := []SavedFavorite{}
	for _, f := range m.favs[userID] {
		out = append(out, f)
	}
	sort.Slice(out, func(i, j int) bool { return out[i].Path < out[j].Path })
	return out, nil
}

func (m *memStore) FavoritePaths(_ context.Context, userID string) (map[string]bool, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	out := map[string]bool{}
	for p := range m.favs[userID] {
		out[p] = true
	}
	return out, nil
}

func (m *memStore) AddFavorite(_ context.Context, userID, path string, size int64) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.favs[userID] == nil {
		m.favs[userID] = map[string]SavedFavorite{}
	}
	m.favs[userID][path] = SavedFavorite{Path: path, Size: size, CreatedAt: time.Now()}
	return nil
}

func (m *memStore) RemoveFavorite(_ context.Context, userID, path string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	delete(m.favs[userID], path)
	return nil
}

func (m *memStore) own(userID string, id int64) (*memPlaylist, error) {
	p := m.playlists[id]
	if p == nil || p.owner != userID {
		return nil, ErrNotFound
	}
	return p, nil
}

func (m *memStore) Playlists(_ context.Context, userID string) ([]Playlist, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	out := []Playlist{}
	for _, p := range m.playlists {
		if p.owner == userID {
			pl := p.p
			pl.ItemCount = len(p.items)
			out = append(out, pl)
		}
	}
	sort.Slice(out, func(i, j int) bool { return out[i].ID < out[j].ID })
	return out, nil
}

func (m *memStore) CreatePlaylist(_ context.Context, userID, name string, limit int) (Playlist, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	count := 0
	for _, p := range m.playlists {
		if p.owner == userID {
			count++
		}
	}
	if count >= limit {
		return Playlist{}, ErrLimit
	}
	p := &memPlaylist{owner: userID, p: Playlist{ID: m.id(), Name: name, CreatedAt: time.Now(), UpdatedAt: time.Now()}}
	m.playlists[p.p.ID] = p
	return p.p, nil
}

func (m *memStore) Playlist(_ context.Context, userID string, id int64) (Playlist, []SavedItem, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	p, err := m.own(userID, id)
	if err != nil {
		return Playlist{}, nil, err
	}
	items := append([]SavedItem(nil), p.items...)
	sort.SliceStable(items, func(i, j int) bool { return items[i].Position < items[j].Position })
	pl := p.p
	pl.ItemCount = len(items)
	return pl, items, nil
}

func (m *memStore) RenamePlaylist(_ context.Context, userID string, id int64, name string) (Playlist, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	p, err := m.own(userID, id)
	if err != nil {
		return Playlist{}, err
	}
	p.p.Name = name
	return p.p, nil
}

func (m *memStore) DeletePlaylist(_ context.Context, userID string, id int64) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	if _, err := m.own(userID, id); err != nil {
		return err
	}
	delete(m.playlists, id)
	return nil
}

func (m *memStore) AddItems(_ context.Context, userID string, id int64, items []ItemInput, limit int) (int, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	p, err := m.own(userID, id)
	if err != nil {
		return 0, err
	}
	if len(p.items)+len(items) > limit {
		return 0, ErrLimit
	}
	next := 0
	for _, it := range p.items {
		if it.Position >= next {
			next = it.Position + 1
		}
	}
	for i, it := range items {
		p.items = append(p.items, SavedItem{ID: m.id(), Position: next + i, Path: it.Path, Size: it.Size, AddedAt: time.Now()})
	}
	return len(items), nil
}

func (m *memStore) RemoveItem(_ context.Context, userID string, id, itemID int64) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	p, err := m.own(userID, id)
	if err != nil {
		return err
	}
	for i, it := range p.items {
		if it.ID == itemID {
			p.items = append(p.items[:i], p.items[i+1:]...)
			return nil
		}
	}
	return ErrNotFound
}

func (m *memStore) RemoveItemsByPath(_ context.Context, userID string, id int64, path string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	p, err := m.own(userID, id)
	if err != nil {
		return err
	}
	kept := p.items[:0]
	for _, it := range p.items {
		if it.Path != path {
			kept = append(kept, it)
		}
	}
	if len(kept) == len(p.items) {
		return ErrNotFound
	}
	p.items = kept
	return nil
}

func (m *memStore) Reorder(_ context.Context, userID string, id int64, itemIDs []int64) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	p, err := m.own(userID, id)
	if err != nil {
		return err
	}
	sort.SliceStable(p.items, func(i, j int) bool { return p.items[i].Position < p.items[j].Position })
	current := make([]int64, len(p.items))
	for i, it := range p.items {
		current[i] = it.ID
	}
	order, err := reorderIDs(current, itemIDs)
	if err != nil {
		return err
	}
	pos := map[int64]int{}
	for i, itemID := range order {
		pos[itemID] = i
	}
	for i := range p.items {
		p.items[i].Position = pos[p.items[i].ID]
	}
	return nil
}

type env struct {
	t       *testing.T
	dir     string
	shared  *sharedspace.Service
	store   *memStore
	handler *Handler
	users   map[string]*domain.User
}

// newEnv builds a shared folder:
//
//	Muzik/Rock/a.mp3, Muzik/Rock/B.FLAC, Muzik/Rock/notes.txt
//	Muzik/Pop/c.m4a, Muzik/yarim.mp3.part, Muzik/Album.part/x.mp3
//	Gizli/secret.ogg, kok.wav
//
// "fan" may read Muzik, "admin" sees everything, "stranger" nothing.
func newEnv(t *testing.T) *env {
	t.Helper()
	dir := filepath.Join(t.TempDir(), "paylasim")
	files := map[string]string{
		"Muzik/Rock/a.mp3":       "aaaaaaaaaa0123456789",
		"Muzik/Rock/B.FLAC":      "flac",
		"Muzik/Rock/notes.txt":   "text",
		"Muzik/Pop/c.m4a":        "m4a",
		"Muzik/yarim.mp3.part":   "partial",
		"Muzik/Album.part/x.mp3": "partial-dir",
		"Gizli/secret.ogg":       "secret",
		"kok.wav":                "root",
	}
	for rel, content := range files {
		full := filepath.Join(dir, filepath.FromSlash(rel))
		if err := os.MkdirAll(filepath.Dir(full), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(full, []byte(content), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	gs := grantStore{grants: map[string][]sharedspace.UserGrant{
		"fan-id": {{Path: "Muzik", Level: sharedspace.LevelRead}},
	}}
	shared, err := sharedspace.New(gs, sharedspace.Options{Dir: dir, Secret: "test-secret-with-enough-entropy-0123456789"})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = shared.Close() })
	// A stray file in the internal directory must never be listed.
	if err := os.MkdirAll(filepath.Join(dir, ".trdriver"), 0o755); err == nil {
		_ = os.WriteFile(filepath.Join(dir, ".trdriver", "ic.mp3"), []byte("x"), 0o644)
	}
	store := newMemStore()
	return &env{
		t: t, dir: dir, shared: shared, store: store,
		handler: NewHandler(NewService(shared, store)),
		users: map[string]*domain.User{
			"fan":      {ID: "fan-id", Role: "user"},
			"admin":    {ID: "admin-id", Role: "admin"},
			"stranger": {ID: "stranger-id", Role: "user"},
		},
	}
}

func (e *env) do(user, method, target string, body any, headers ...string) *httptest.ResponseRecorder {
	e.t.Helper()
	var reader io.Reader
	if body != nil {
		data, _ := json.Marshal(body)
		reader = bytes.NewReader(data)
	}
	req := httptest.NewRequest(method, target, reader)
	for i := 0; i+1 < len(headers); i += 2 {
		req.Header.Set(headers[i], headers[i+1])
	}
	if u := e.users[user]; u != nil {
		req = req.WithContext(auth.WithUser(req.Context(), u))
	}
	rec := httptest.NewRecorder()
	e.handler.ServeHTTP(rec, req)
	return rec
}

func decode[T any](t *testing.T, rec *httptest.ResponseRecorder) T {
	t.Helper()
	var v T
	if err := json.Unmarshal(rec.Body.Bytes(), &v); err != nil {
		t.Fatalf("decode %q: %v", rec.Body.String(), err)
	}
	return v
}

func want(t *testing.T, rec *httptest.ResponseRecorder, status int, what string) {
	t.Helper()
	if rec.Code != status {
		t.Fatalf("%s: status %d, want %d: %s", what, rec.Code, status, rec.Body.String())
	}
}

func paths(tracks []Track) []string {
	out := make([]string, len(tracks))
	for i, tr := range tracks {
		out[i] = tr.Path
	}
	return out
}

func TestAudioType(t *testing.T) {
	cases := map[string]string{
		"a.mp3": "audio/mpeg", "B.FLAC": "audio/flac", "c.M4A": "audio/mp4", "d.aac": "audio/aac",
		"e.ogg": "audio/ogg", "f.opus": "audio/opus", "g.WAV": "audio/wav", "h.txt": "", "i.mp3.part": "",
	}
	for name, wantType := range cases {
		if got := AudioType(name); got != wantType {
			t.Errorf("AudioType(%q) = %q, want %q", name, got, wantType)
		}
	}
}

func TestLibraryScanSkipsPartialAndInternalAndFiltersPermissions(t *testing.T) {
	e := newEnv(t)

	lib := decode[Library](t, e.do("fan", http.MethodGet, BasePath+"library?recursive=1", nil))
	got := strings.Join(paths(lib.Tracks), ",")
	if got != "Muzik/Pop/c.m4a,Muzik/Rock/a.mp3,Muzik/Rock/B.FLAC" {
		t.Fatalf("fan tracks = %s", got)
	}
	var folders []string
	for _, f := range lib.Folders {
		folders = append(folders, f.Path)
	}
	if strings.Join(folders, ",") != "Muzik/Pop,Muzik/Rock" {
		t.Fatalf("fan folders = %v", folders)
	}

	admin := decode[Library](t, e.do("admin", http.MethodGet, BasePath+"library?recursive=1", nil))
	all := strings.Join(paths(admin.Tracks), ",")
	for _, bad := range []string{".part", ".trdriver", "notes.txt"} {
		if strings.Contains(all, bad) {
			t.Fatalf("admin library contains %s: %s", bad, all)
		}
	}
	if !strings.Contains(all, "Gizli/secret.ogg") || !strings.Contains(all, "kok.wav") {
		t.Fatalf("admin library = %s", all)
	}

	// Non-recursive: direct sub-folders and tracks only.
	dir := decode[Library](t, e.do("fan", http.MethodGet, BasePath+"library?path=Muzik", nil))
	if len(dir.Tracks) != 0 || len(dir.Folders) != 2 {
		t.Fatalf("Muzik listing = %+v", dir)
	}
	// Search walks recursively.
	found := decode[Library](t, e.do("fan", http.MethodGet, BasePath+"library?q=flac", nil))
	if strings.Join(paths(found.Tracks), ",") != "Muzik/Rock/B.FLAC" {
		t.Fatalf("search = %v", paths(found.Tracks))
	}

	want(t, e.do("fan", http.MethodGet, BasePath+"library?path=Gizli", nil), http.StatusForbidden, "fan on Gizli")
	want(t, e.do("stranger", http.MethodGet, BasePath+"library", nil), http.StatusForbidden, "stranger")
	want(t, e.do("fan", http.MethodGet, BasePath+"library?path=Muzik/Album.part", nil), http.StatusNotFound, "partial folder")
	want(t, e.do("fan", http.MethodGet, BasePath+"library?path=../etc", nil), http.StatusBadRequest, "traversal")
	want(t, e.do("", http.MethodGet, BasePath+"library", nil), http.StatusUnauthorized, "anonymous")
}

func TestStreamRangeInline(t *testing.T) {
	e := newEnv(t)
	rec := e.do("fan", http.MethodGet, BasePath+"stream?path=Muzik/Rock/a.mp3", nil, "Range", "bytes=10-14")
	want(t, rec, http.StatusPartialContent, "range")
	if rec.Body.String() != "01234" {
		t.Fatalf("range body = %q", rec.Body.String())
	}
	if ct := rec.Header().Get("Content-Type"); ct != "audio/mpeg" {
		t.Fatalf("content type = %q", ct)
	}
	if cd := rec.Header().Get("Content-Disposition"); !strings.HasPrefix(cd, "inline") {
		t.Fatalf("disposition = %q", cd)
	}
	if cr := rec.Header().Get("Content-Range"); cr != "bytes 10-14/20" {
		t.Fatalf("content range = %q", cr)
	}
	full := e.do("fan", http.MethodGet, BasePath+"stream?path=Muzik/Rock/B.FLAC", nil)
	want(t, full, http.StatusOK, "full")
	if full.Header().Get("Content-Type") != "audio/flac" || full.Header().Get("Accept-Ranges") != "bytes" {
		t.Fatalf("flac headers = %v", full.Header())
	}
	want(t, e.do("fan", http.MethodGet, BasePath+"stream?path=Gizli/secret.ogg", nil), http.StatusForbidden, "forbidden stream")
	want(t, e.do("fan", http.MethodGet, BasePath+"stream?path=Muzik/Rock/notes.txt", nil), http.StatusUnsupportedMediaType, "not audio")
	want(t, e.do("fan", http.MethodGet, BasePath+"stream?path=Muzik/yarim.mp3.part", nil), http.StatusNotFound, "partial file")
	want(t, e.do("admin", http.MethodGet, BasePath+"stream?path=.trdriver/ic.mp3", nil), http.StatusBadRequest, "internal dir")
	want(t, e.do("fan", http.MethodGet, BasePath+"stream?path=Muzik/Rock/yok.mp3", nil), http.StatusNotFound, "missing")
}

func TestFavorites(t *testing.T) {
	e := newEnv(t)
	want(t, e.do("fan", http.MethodPut, BasePath+"favorites", map[string]string{"path": "Muzik/Rock/a.mp3"}), http.StatusOK, "like")
	want(t, e.do("fan", http.MethodPut, BasePath+"favorites", map[string]string{"path": "Muzik/Pop/c.m4a"}), http.StatusOK, "like 2")
	want(t, e.do("fan", http.MethodPut, BasePath+"favorites", map[string]string{"path": "Gizli/secret.ogg"}), http.StatusForbidden, "like forbidden")
	want(t, e.do("fan", http.MethodPut, BasePath+"favorites", map[string]string{"path": "Muzik/Rock/notes.txt"}), http.StatusUnsupportedMediaType, "like text")

	lib := decode[Library](t, e.do("fan", http.MethodGet, BasePath+"library?path=Muzik/Rock", nil))
	for _, tr := range lib.Tracks {
		if tr.IsFavorite != (tr.Path == "Muzik/Rock/a.mp3") {
			t.Fatalf("isFavorite wrong on %+v", tr)
		}
	}
	// A deleted file stays listed as missing.
	if err := os.Remove(filepath.Join(e.dir, "Muzik", "Pop", "c.m4a")); err != nil {
		t.Fatal(err)
	}
	// A favourite in a folder the user lost access to disappears.
	_ = e.store.AddFavorite(context.Background(), "fan-id", "Gizli/secret.ogg", 6)
	favs := decode[[]Track](t, e.do("fan", http.MethodGet, BasePath+"favorites", nil))
	if len(favs) != 2 {
		t.Fatalf("favorites = %+v", favs)
	}
	for _, f := range favs {
		if f.Path == "Gizli/secret.ogg" {
			t.Fatal("forbidden favourite leaked")
		}
		if f.Missing != (f.Path == "Muzik/Pop/c.m4a") || !f.IsFavorite {
			t.Fatalf("favourite flags wrong: %+v", f)
		}
	}
	want(t, e.do("fan", http.MethodDelete, BasePath+"favorites?path=Muzik/Pop/c.m4a", nil), http.StatusOK, "unlike")
	favs = decode[[]Track](t, e.do("fan", http.MethodGet, BasePath+"favorites", nil))
	if len(favs) != 1 || favs[0].Path != "Muzik/Rock/a.mp3" {
		t.Fatalf("after unlike = %+v", favs)
	}
}

func TestPlaylistsCRUDAndOrder(t *testing.T) {
	e := newEnv(t)
	want(t, e.do("fan", http.MethodPost, BasePath+"playlists", map[string]string{"name": "  "}), http.StatusBadRequest, "blank name")
	created := e.do("fan", http.MethodPost, BasePath+"playlists", map[string]string{"name": "Yol"})
	want(t, created, http.StatusCreated, "create")
	pl := decode[Playlist](t, created)
	base := BasePath + "playlists/" + itoa(pl.ID)

	add := e.do("fan", http.MethodPost, base+"/items", map[string]any{"paths": []string{
		"Muzik/Rock/a.mp3", "Muzik/Rock/B.FLAC", "Muzik/Pop/c.m4a", "Gizli/secret.ogg", "Muzik/Rock/notes.txt",
	}})
	want(t, add, http.StatusOK, "add batch")
	res := decode[AddResult](t, add)
	if res.Added != 3 || res.Skipped != 2 {
		t.Fatalf("add result = %+v", res)
	}
	want(t, e.do("fan", http.MethodPost, base+"/items", map[string]string{"path": "Gizli/secret.ogg"}), http.StatusForbidden, "add forbidden single")

	detail := decode[PlaylistDetail](t, e.do("fan", http.MethodGet, base, nil))
	if len(detail.Items) != 3 || detail.Items[0].Track.Path != "Muzik/Rock/a.mp3" {
		t.Fatalf("detail = %+v", detail)
	}
	ids := []int64{detail.Items[2].ID, detail.Items[0].ID}
	want(t, e.do("fan", http.MethodPut, base+"/order", map[string]any{"item_ids": ids}), http.StatusOK, "reorder")
	detail = decode[PlaylistDetail](t, e.do("fan", http.MethodGet, base, nil))
	order := []string{detail.Items[0].Track.Path, detail.Items[1].Track.Path, detail.Items[2].Track.Path}
	if strings.Join(order, ",") != "Muzik/Pop/c.m4a,Muzik/Rock/a.mp3,Muzik/Rock/B.FLAC" {
		t.Fatalf("order = %v", order)
	}
	want(t, e.do("fan", http.MethodPut, base+"/order", map[string]any{"itemIds": []int64{999}}), http.StatusBadRequest, "foreign item")

	want(t, e.do("fan", http.MethodPatch, base, map[string]string{"name": "Uzun Yol"}), http.StatusOK, "rename")
	want(t, e.do("fan", http.MethodDelete, base+"/items/"+itoa(detail.Items[0].ID), nil), http.StatusOK, "remove item")
	want(t, e.do("fan", http.MethodDelete, base+"/items?path=Muzik/Rock/B.FLAC", nil), http.StatusOK, "remove by path")
	lists := decode[[]Playlist](t, e.do("fan", http.MethodGet, BasePath+"playlists", nil))
	if len(lists) != 1 || lists[0].Name != "Uzun Yol" || lists[0].ItemCount != 1 {
		t.Fatalf("playlists = %+v", lists)
	}

	// Another user cannot see or change it.
	want(t, e.do("admin", http.MethodGet, base, nil), http.StatusNotFound, "other user get")
	want(t, e.do("admin", http.MethodDelete, base, nil), http.StatusNotFound, "other user delete")

	want(t, e.do("fan", http.MethodDelete, base, nil), http.StatusOK, "delete")
	want(t, e.do("fan", http.MethodGet, base, nil), http.StatusNotFound, "deleted")
}

func itoa(v int64) string { return strconvFormat(v) }
