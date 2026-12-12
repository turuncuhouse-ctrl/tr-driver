package music

import (
	"encoding/json"
	"errors"
	"log"
	"mime"
	"net/http"
	"strconv"
	"strings"

	"necipdrive/internal/auth"
	"necipdrive/internal/httpx"
	"necipdrive/internal/ratelimit"
	"necipdrive/internal/sharedspace"
)

// BasePath is where the music API is mounted, behind auth.RequireAuth.
const BasePath = "/api/music/"

// Handler exposes the music library over HTTP.
type Handler struct {
	service     *Service
	readLimit   *ratelimit.Limiter
	streamLimit *ratelimit.Limiter
	writeLimit  *ratelimit.Limiter
}

func NewHandler(service *Service) *Handler {
	return &Handler{
		service:     service,
		readLimit:   ratelimit.New(600, 200),
		streamLimit: ratelimit.New(1200, 400), // players seek with many ranged requests
		writeLimit:  ratelimit.New(300, 120),
	}
}

func writeError(w http.ResponseWriter, err error) {
	switch {
	case errors.Is(err, sharedspace.ErrForbidden):
		httpx.Error(w, http.StatusForbidden, sharedspace.ErrForbidden.Error())
	case errors.Is(err, ErrNotFound), errors.Is(err, sharedspace.ErrNotFound):
		httpx.Error(w, http.StatusNotFound, ErrNotFound.Error())
	case errors.Is(err, ErrNotAudio):
		httpx.Error(w, http.StatusUnsupportedMediaType, err.Error())
	case errors.Is(err, ErrLimit):
		httpx.Error(w, http.StatusConflict, err.Error())
	case errors.Is(err, ErrInvalid), errors.Is(err, ErrInvalidName), errors.Is(err, sharedspace.ErrInvalidPath),
		errors.Is(err, sharedspace.ErrIsDir), errors.Is(err, sharedspace.ErrNotDir):
		httpx.Error(w, http.StatusBadRequest, err.Error())
	default:
		log.Printf("music: %v", err)
		httpx.Error(w, http.StatusInternalServerError, "işlem tamamlanamadı")
	}
}

func methodNotAllowed(w http.ResponseWriter, allowed string) {
	w.Header().Set("Allow", allowed)
	httpx.Error(w, http.StatusMethodNotAllowed, "method not allowed")
}

func readSmallJSON(w http.ResponseWriter, r *http.Request, dst any) error {
	r.Body = http.MaxBytesReader(w, r.Body, 256<<10)
	defer r.Body.Close()
	return json.NewDecoder(r.Body).Decode(dst)
}

func ok(w http.ResponseWriter, status string) {
	httpx.WriteJSON(w, http.StatusOK, map[string]string{"status": status})
}

// ServeHTTP routes requests under BasePath.
func (h *Handler) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	user := auth.UserFromContext(r.Context())
	if user == nil || user.ID == "" {
		httpx.Error(w, http.StatusUnauthorized, "oturum gerekli")
		return
	}
	actor := sharedspace.Actor{ID: user.ID, Role: user.Role}
	route := strings.Trim(strings.TrimPrefix(r.URL.Path, BasePath), "/")
	limiter := h.readLimit
	switch {
	case route == "stream":
		limiter = h.streamLimit
	case r.Method != http.MethodGet && r.Method != http.MethodHead:
		limiter = h.writeLimit
	}
	if !limiter.Allow(actor.ID) {
		limiter.Reject(w)
		httpx.Error(w, http.StatusTooManyRequests, "çok fazla istek; lütfen biraz bekleyin")
		return
	}
	parts := strings.Split(route, "/")
	switch {
	case route == "library":
		h.library(w, r, actor)
	case route == "stream":
		h.stream(w, r, actor)
	case route == "favorites":
		h.favorites(w, r, actor)
	case route == "playlists":
		h.playlists(w, r, actor)
	case len(parts) >= 2 && parts[0] == "playlists":
		id, err := strconv.ParseInt(parts[1], 10, 64)
		if err != nil || id <= 0 {
			httpx.Error(w, http.StatusNotFound, ErrNotFound.Error())
			return
		}
		switch {
		case len(parts) == 2:
			h.playlist(w, r, actor, id)
		case len(parts) == 3 && parts[2] == "items":
			h.items(w, r, actor, id, 0)
		case len(parts) == 4 && parts[2] == "items":
			itemID, err := strconv.ParseInt(parts[3], 10, 64)
			if err != nil || itemID <= 0 {
				httpx.Error(w, http.StatusNotFound, ErrNotFound.Error())
				return
			}
			h.items(w, r, actor, id, itemID)
		case len(parts) == 3 && parts[2] == "order":
			h.order(w, r, actor, id)
		default:
			httpx.Error(w, http.StatusNotFound, "bulunamadı")
		}
	default:
		httpx.Error(w, http.StatusNotFound, "bulunamadı")
	}
}

func (h *Handler) library(w http.ResponseWriter, r *http.Request, actor sharedspace.Actor) {
	if r.Method != http.MethodGet {
		methodNotAllowed(w, http.MethodGet)
		return
	}
	q := r.URL.Query()
	recursive := q.Get("recursive") == "1" || strings.EqualFold(q.Get("recursive"), "true")
	lib, err := h.service.Library(r.Context(), actor, q.Get("path"), recursive, q.Get("q"))
	if err != nil {
		writeError(w, err)
		return
	}
	httpx.WriteJSON(w, http.StatusOK, lib)
}

// stream serves an audio file inline with Range support (206 Partial
// Content) so players can seek. Shared content is untrusted, so the response
// is sandboxed and never sniffed.
func (h *Handler) stream(w http.ResponseWriter, r *http.Request, actor sharedspace.Actor) {
	if r.Method != http.MethodGet && r.Method != http.MethodHead {
		methodNotAllowed(w, "GET, HEAD")
		return
	}
	file, info, contentType, err := h.service.Open(r.Context(), actor, r.URL.Query().Get("path"))
	if err != nil {
		writeError(w, err)
		return
	}
	defer file.Close()
	header := w.Header()
	header.Set("Content-Type", contentType)
	header.Set("Content-Disposition", mime.FormatMediaType("inline", map[string]string{"filename": info.Name()}))
	header.Set("Content-Security-Policy", "sandbox; default-src 'none'")
	header.Set("X-Content-Type-Options", "nosniff")
	header.Set("Cache-Control", "private, no-cache")
	http.ServeContent(w, r, "", info.ModTime(), file)
}

type pathBody struct {
	Path  string   `json:"path"`
	Paths []string `json:"paths"`
}

func (h *Handler) favorites(w http.ResponseWriter, r *http.Request, actor sharedspace.Actor) {
	switch r.Method {
	case http.MethodGet:
		items, err := h.service.Favorites(r.Context(), actor)
		if err != nil {
			writeError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, items)
	case http.MethodPut, http.MethodPost:
		var body pathBody
		if err := readSmallJSON(w, r, &body); err != nil {
			httpx.Error(w, http.StatusBadRequest, "geçersiz istek")
			return
		}
		track, err := h.service.AddFavorite(r.Context(), actor, body.Path)
		if err != nil {
			writeError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, track)
	case http.MethodDelete:
		p := r.URL.Query().Get("path")
		if p == "" && r.ContentLength > 0 {
			var body pathBody
			if err := readSmallJSON(w, r, &body); err == nil {
				p = body.Path
			}
		}
		if err := h.service.RemoveFavorite(r.Context(), actor, p); err != nil {
			writeError(w, err)
			return
		}
		ok(w, "deleted")
	default:
		methodNotAllowed(w, "GET, PUT, DELETE")
	}
}

type nameBody struct {
	Name string `json:"name"`
}

func (h *Handler) playlists(w http.ResponseWriter, r *http.Request, actor sharedspace.Actor) {
	switch r.Method {
	case http.MethodGet:
		items, err := h.service.Playlists(r.Context(), actor)
		if err != nil {
			writeError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, items)
	case http.MethodPost:
		var body nameBody
		if err := readSmallJSON(w, r, &body); err != nil {
			httpx.Error(w, http.StatusBadRequest, "geçersiz istek")
			return
		}
		p, err := h.service.CreatePlaylist(r.Context(), actor, body.Name)
		if err != nil {
			writeError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusCreated, p)
	default:
		methodNotAllowed(w, "GET, POST")
	}
}

func (h *Handler) playlist(w http.ResponseWriter, r *http.Request, actor sharedspace.Actor, id int64) {
	switch r.Method {
	case http.MethodGet:
		p, err := h.service.Playlist(r.Context(), actor, id)
		if err != nil {
			writeError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, p)
	case http.MethodPatch, http.MethodPut:
		var body nameBody
		if err := readSmallJSON(w, r, &body); err != nil {
			httpx.Error(w, http.StatusBadRequest, "geçersiz istek")
			return
		}
		p, err := h.service.RenamePlaylist(r.Context(), actor, id, body.Name)
		if err != nil {
			writeError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, p)
	case http.MethodDelete:
		if err := h.service.DeletePlaylist(r.Context(), actor, id); err != nil {
			writeError(w, err)
			return
		}
		ok(w, "deleted")
	default:
		methodNotAllowed(w, "GET, PATCH, DELETE")
	}
}

func (h *Handler) items(w http.ResponseWriter, r *http.Request, actor sharedspace.Actor, id, itemID int64) {
	switch {
	case r.Method == http.MethodPost && itemID == 0:
		var body pathBody
		if err := readSmallJSON(w, r, &body); err != nil {
			httpx.Error(w, http.StatusBadRequest, "geçersiz istek")
			return
		}
		paths := body.Paths
		if body.Path != "" {
			paths = append([]string{body.Path}, paths...)
		}
		result, err := h.service.AddItems(r.Context(), actor, id, paths)
		if err != nil {
			writeError(w, err)
			return
		}
		httpx.WriteJSON(w, http.StatusOK, result)
	case r.Method == http.MethodDelete && itemID > 0:
		if err := h.service.RemoveItem(r.Context(), actor, id, itemID); err != nil {
			writeError(w, err)
			return
		}
		ok(w, "deleted")
	case r.Method == http.MethodDelete:
		if err := h.service.RemoveItemsByPath(r.Context(), actor, id, r.URL.Query().Get("path")); err != nil {
			writeError(w, err)
			return
		}
		ok(w, "deleted")
	default:
		methodNotAllowed(w, "POST, DELETE")
	}
}

func (h *Handler) order(w http.ResponseWriter, r *http.Request, actor sharedspace.Actor, id int64) {
	if r.Method != http.MethodPut && r.Method != http.MethodPost {
		methodNotAllowed(w, http.MethodPut)
		return
	}
	var body struct {
		ItemIDs      []int64 `json:"itemIds"`
		ItemIDsSnake []int64 `json:"item_ids"`
	}
	if err := readSmallJSON(w, r, &body); err != nil {
		httpx.Error(w, http.StatusBadRequest, "geçersiz istek")
		return
	}
	ids := body.ItemIDs
	if len(ids) == 0 {
		ids = body.ItemIDsSnake
	}
	if err := h.service.Reorder(r.Context(), actor, id, ids); err != nil {
		writeError(w, err)
		return
	}
	ok(w, "ok")
}
