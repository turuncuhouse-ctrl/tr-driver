package music

import (
	"context"
	"errors"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

// Playlist is a user's playlist.
type Playlist struct {
	ID        int64     `json:"id"`
	Name      string    `json:"name"`
	ItemCount int       `json:"itemCount"`
	CreatedAt time.Time `json:"createdAt"`
	UpdatedAt time.Time `json:"updatedAt"`
}

// SavedFavorite is a stored like.
type SavedFavorite struct {
	Path      string
	Size      int64
	CreatedAt time.Time
}

// SavedItem is a stored playlist entry.
type SavedItem struct {
	ID       int64
	Position int
	Path     string
	Size     int64
	AddedAt  time.Time
}

// ItemInput is a validated path to add to a playlist.
type ItemInput struct {
	Path string
	Size int64
}

// Store keeps favourites and playlists. Every method is scoped to userID:
// another user's playlist id behaves exactly like a missing one.
type Store interface {
	Favorites(ctx context.Context, userID string) ([]SavedFavorite, error)
	FavoritePaths(ctx context.Context, userID string) (map[string]bool, error)
	AddFavorite(ctx context.Context, userID, path string, size int64) error
	RemoveFavorite(ctx context.Context, userID, path string) error

	Playlists(ctx context.Context, userID string) ([]Playlist, error)
	CreatePlaylist(ctx context.Context, userID, name string, limit int) (Playlist, error)
	Playlist(ctx context.Context, userID string, id int64) (Playlist, []SavedItem, error)
	RenamePlaylist(ctx context.Context, userID string, id int64, name string) (Playlist, error)
	DeletePlaylist(ctx context.Context, userID string, id int64) error
	// AddItems appends items after the current last one and returns how many
	// were added. It fails with ErrLimit when the playlist would exceed limit.
	AddItems(ctx context.Context, userID string, id int64, items []ItemInput, limit int) (int, error)
	RemoveItem(ctx context.Context, userID string, id, itemID int64) error
	RemoveItemsByPath(ctx context.Context, userID string, id int64, path string) error
	// Reorder moves the listed items to the front in the given order. Every id
	// must belong to the playlist.
	Reorder(ctx context.Context, userID string, id int64, itemIDs []int64) error
}

// PostgresStore is the Store backed by the server database (tables
// music_favorites, music_playlists and music_playlist_items).
type PostgresStore struct {
	db *pgxpool.Pool
}

func NewPostgresStore(db *pgxpool.Pool) *PostgresStore { return &PostgresStore{db: db} }

func (s *PostgresStore) Favorites(ctx context.Context, userID string) ([]SavedFavorite, error) {
	rows, err := s.db.Query(ctx, `
		select path, size, created_at from music_favorites
		where user_id = $1 order by created_at desc, path`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []SavedFavorite{}
	for rows.Next() {
		var f SavedFavorite
		if err := rows.Scan(&f.Path, &f.Size, &f.CreatedAt); err != nil {
			return nil, err
		}
		out = append(out, f)
	}
	return out, rows.Err()
}

func (s *PostgresStore) FavoritePaths(ctx context.Context, userID string) (map[string]bool, error) {
	rows, err := s.db.Query(ctx, `select path from music_favorites where user_id = $1`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string]bool{}
	for rows.Next() {
		var p string
		if err := rows.Scan(&p); err != nil {
			return nil, err
		}
		out[p] = true
	}
	return out, rows.Err()
}

func (s *PostgresStore) AddFavorite(ctx context.Context, userID, path string, size int64) error {
	_, err := s.db.Exec(ctx, `
		insert into music_favorites (user_id, path, size) values ($1, $2, $3)
		on conflict (user_id, path) do update set size = excluded.size`, userID, path, size)
	return err
}

func (s *PostgresStore) RemoveFavorite(ctx context.Context, userID, path string) error {
	_, err := s.db.Exec(ctx, `delete from music_favorites where user_id = $1 and path = $2`, userID, path)
	return err
}

func (s *PostgresStore) Playlists(ctx context.Context, userID string) ([]Playlist, error) {
	rows, err := s.db.Query(ctx, `
		select p.id, p.name, p.created_at, p.updated_at,
		       (select count(*) from music_playlist_items i where i.playlist_id = p.id)
		from music_playlists p
		where p.user_id = $1
		order by lower(p.name), p.id`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []Playlist{}
	for rows.Next() {
		var p Playlist
		if err := rows.Scan(&p.ID, &p.Name, &p.CreatedAt, &p.UpdatedAt, &p.ItemCount); err != nil {
			return nil, err
		}
		out = append(out, p)
	}
	return out, rows.Err()
}

func (s *PostgresStore) CreatePlaylist(ctx context.Context, userID, name string, limit int) (Playlist, error) {
	var count int
	if err := s.db.QueryRow(ctx, `select count(*) from music_playlists where user_id = $1`, userID).Scan(&count); err != nil {
		return Playlist{}, err
	}
	if count >= limit {
		return Playlist{}, ErrLimit
	}
	var p Playlist
	err := s.db.QueryRow(ctx, `
		insert into music_playlists (user_id, name) values ($1, $2)
		returning id, name, created_at, updated_at`, userID, name).Scan(&p.ID, &p.Name, &p.CreatedAt, &p.UpdatedAt)
	return p, err
}

func (s *PostgresStore) playlistRow(ctx context.Context, q pgx.Tx, userID string, id int64, lock bool) (Playlist, error) {
	query := `select id, name, created_at, updated_at from music_playlists where id = $1 and user_id = $2`
	if lock {
		query += ` for update`
	}
	var p Playlist
	var err error
	if q != nil {
		err = q.QueryRow(ctx, query, id, userID).Scan(&p.ID, &p.Name, &p.CreatedAt, &p.UpdatedAt)
	} else {
		err = s.db.QueryRow(ctx, query, id, userID).Scan(&p.ID, &p.Name, &p.CreatedAt, &p.UpdatedAt)
	}
	if errors.Is(err, pgx.ErrNoRows) {
		return Playlist{}, ErrNotFound
	}
	return p, err
}

func (s *PostgresStore) Playlist(ctx context.Context, userID string, id int64) (Playlist, []SavedItem, error) {
	p, err := s.playlistRow(ctx, nil, userID, id, false)
	if err != nil {
		return Playlist{}, nil, err
	}
	rows, err := s.db.Query(ctx, `
		select id, position, path, size, added_at from music_playlist_items
		where playlist_id = $1 order by position, id`, id)
	if err != nil {
		return Playlist{}, nil, err
	}
	defer rows.Close()
	items := []SavedItem{}
	for rows.Next() {
		var it SavedItem
		if err := rows.Scan(&it.ID, &it.Position, &it.Path, &it.Size, &it.AddedAt); err != nil {
			return Playlist{}, nil, err
		}
		items = append(items, it)
	}
	if err := rows.Err(); err != nil {
		return Playlist{}, nil, err
	}
	p.ItemCount = len(items)
	return p, items, nil
}

func (s *PostgresStore) RenamePlaylist(ctx context.Context, userID string, id int64, name string) (Playlist, error) {
	var p Playlist
	err := s.db.QueryRow(ctx, `
		update music_playlists set name = $3, updated_at = now()
		where id = $1 and user_id = $2
		returning id, name, created_at, updated_at`, id, userID, name).Scan(&p.ID, &p.Name, &p.CreatedAt, &p.UpdatedAt)
	if errors.Is(err, pgx.ErrNoRows) {
		return Playlist{}, ErrNotFound
	}
	if err != nil {
		return Playlist{}, err
	}
	if err := s.db.QueryRow(ctx, `select count(*) from music_playlist_items where playlist_id = $1`, id).Scan(&p.ItemCount); err != nil {
		return Playlist{}, err
	}
	return p, nil
}

func (s *PostgresStore) DeletePlaylist(ctx context.Context, userID string, id int64) error {
	tag, err := s.db.Exec(ctx, `delete from music_playlists where id = $1 and user_id = $2`, id, userID)
	if err != nil {
		return err
	}
	if tag.RowsAffected() == 0 {
		return ErrNotFound
	}
	return nil
}

// withPlaylist runs fn in a transaction holding a row lock on the caller's
// playlist, so concurrent edits of the same playlist are serialised.
func (s *PostgresStore) withPlaylist(ctx context.Context, userID string, id int64, fn func(tx pgx.Tx) error) error {
	tx, err := s.db.Begin(ctx)
	if err != nil {
		return err
	}
	defer tx.Rollback(ctx)
	if _, err := s.playlistRow(ctx, tx, userID, id, true); err != nil {
		return err
	}
	if err := fn(tx); err != nil {
		return err
	}
	if _, err := tx.Exec(ctx, `update music_playlists set updated_at = now() where id = $1`, id); err != nil {
		return err
	}
	return tx.Commit(ctx)
}

func (s *PostgresStore) AddItems(ctx context.Context, userID string, id int64, items []ItemInput, limit int) (int, error) {
	added := 0
	err := s.withPlaylist(ctx, userID, id, func(tx pgx.Tx) error {
		var count, next int
		if err := tx.QueryRow(ctx, `
			select count(*), coalesce(max(position) + 1, 0)
			from music_playlist_items where playlist_id = $1`, id).Scan(&count, &next); err != nil {
			return err
		}
		if count+len(items) > limit {
			return ErrLimit
		}
		batch := &pgx.Batch{}
		for i, it := range items {
			batch.Queue(`insert into music_playlist_items (playlist_id, position, path, size) values ($1, $2, $3, $4)`,
				id, next+i, it.Path, it.Size)
		}
		results := tx.SendBatch(ctx, batch)
		for range items {
			if _, err := results.Exec(); err != nil {
				results.Close()
				return err
			}
			added++
		}
		return results.Close()
	})
	if err != nil {
		return 0, err
	}
	return added, nil
}

func (s *PostgresStore) RemoveItem(ctx context.Context, userID string, id, itemID int64) error {
	return s.withPlaylist(ctx, userID, id, func(tx pgx.Tx) error {
		tag, err := tx.Exec(ctx, `delete from music_playlist_items where id = $1 and playlist_id = $2`, itemID, id)
		if err != nil {
			return err
		}
		if tag.RowsAffected() == 0 {
			return ErrNotFound
		}
		return nil
	})
}

func (s *PostgresStore) RemoveItemsByPath(ctx context.Context, userID string, id int64, path string) error {
	return s.withPlaylist(ctx, userID, id, func(tx pgx.Tx) error {
		tag, err := tx.Exec(ctx, `delete from music_playlist_items where playlist_id = $1 and path = $2`, id, path)
		if err != nil {
			return err
		}
		if tag.RowsAffected() == 0 {
			return ErrNotFound
		}
		return nil
	})
}

func (s *PostgresStore) Reorder(ctx context.Context, userID string, id int64, itemIDs []int64) error {
	return s.withPlaylist(ctx, userID, id, func(tx pgx.Tx) error {
		rows, err := tx.Query(ctx, `select id from music_playlist_items where playlist_id = $1 order by position, id`, id)
		if err != nil {
			return err
		}
		var current []int64
		for rows.Next() {
			var itemID int64
			if err := rows.Scan(&itemID); err != nil {
				rows.Close()
				return err
			}
			current = append(current, itemID)
		}
		rows.Close()
		if err := rows.Err(); err != nil {
			return err
		}
		order, err := reorderIDs(current, itemIDs)
		if err != nil {
			return err
		}
		batch := &pgx.Batch{}
		for pos, itemID := range order {
			batch.Queue(`update music_playlist_items set position = $1 where id = $2 and playlist_id = $3`, pos, itemID, id)
		}
		return tx.SendBatch(ctx, batch).Close()
	})
}

// reorderIDs returns the new order: wanted first, then the rest of current in
// their existing order. Every wanted id must be in current.
func reorderIDs(current, wanted []int64) ([]int64, error) {
	known := make(map[int64]bool, len(current))
	for _, id := range current {
		known[id] = true
	}
	first := make(map[int64]bool, len(wanted))
	out := make([]int64, 0, len(current))
	for _, id := range wanted {
		if !known[id] || first[id] {
			return nil, ErrInvalid
		}
		first[id] = true
		out = append(out, id)
	}
	for _, id := range current {
		if !first[id] {
			out = append(out, id)
		}
	}
	return out, nil
}
