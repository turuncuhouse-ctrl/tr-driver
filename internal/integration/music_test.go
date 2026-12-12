package integration

import (
	"context"
	"errors"
	"testing"

	"necipdrive/internal/music"
)

// The music store against PostgreSQL: favourites, playlist CRUD, ordering and
// per-user isolation.
func TestMusicStoreWithPostgres(t *testing.T) {
	db, cfg := testDB(t)
	ctx := context.Background()
	store := music.NewPostgresStore(db)
	owner := sharedUser(t, db, cfg, "user")
	other := sharedUser(t, db, cfg, "user")

	if err := store.AddFavorite(ctx, owner.ID, "Muzik/a.mp3", 10); err != nil {
		t.Fatal(err)
	}
	if err := store.AddFavorite(ctx, owner.ID, "Muzik/a.mp3", 12); err != nil {
		t.Fatalf("like twice: %v", err)
	}
	favs, err := store.Favorites(ctx, owner.ID)
	if err != nil || len(favs) != 1 || favs[0].Size != 12 {
		t.Fatalf("favorites = %+v, %v", favs, err)
	}
	if others, _ := store.FavoritePaths(ctx, other.ID); len(others) != 0 {
		t.Fatalf("favourites leaked to another user: %v", others)
	}
	if err := store.RemoveFavorite(ctx, owner.ID, "Muzik/a.mp3"); err != nil {
		t.Fatal(err)
	}

	pl, err := store.CreatePlaylist(ctx, owner.ID, "Yol", 10)
	if err != nil {
		t.Fatal(err)
	}
	added, err := store.AddItems(ctx, owner.ID, pl.ID, []music.ItemInput{{Path: "a.mp3", Size: 1}, {Path: "b.mp3", Size: 2}, {Path: "c.mp3", Size: 3}}, 100)
	if err != nil || added != 3 {
		t.Fatalf("add = %d, %v", added, err)
	}
	if _, err := store.AddItems(ctx, owner.ID, pl.ID, []music.ItemInput{{Path: "d.mp3"}}, 3); !errors.Is(err, music.ErrLimit) {
		t.Fatalf("limit err = %v", err)
	}
	_, items, err := store.Playlist(ctx, owner.ID, pl.ID)
	if err != nil || len(items) != 3 {
		t.Fatalf("items = %+v, %v", items, err)
	}
	if err := store.Reorder(ctx, owner.ID, pl.ID, []int64{items[2].ID}); err != nil {
		t.Fatal(err)
	}
	_, items, _ = store.Playlist(ctx, owner.ID, pl.ID)
	if items[0].Path != "c.mp3" || items[1].Path != "a.mp3" || items[2].Path != "b.mp3" {
		t.Fatalf("order = %+v", items)
	}
	if err := store.RemoveItemsByPath(ctx, owner.ID, pl.ID, "a.mp3"); err != nil {
		t.Fatal(err)
	}
	if _, _, err := store.Playlist(ctx, other.ID, pl.ID); !errors.Is(err, music.ErrNotFound) {
		t.Fatalf("other user sees playlist: %v", err)
	}
	if _, err := store.RenamePlaylist(ctx, other.ID, pl.ID, "x"); !errors.Is(err, music.ErrNotFound) {
		t.Fatalf("other user renamed: %v", err)
	}
	renamed, err := store.RenamePlaylist(ctx, owner.ID, pl.ID, "Uzun Yol")
	if err != nil || renamed.Name != "Uzun Yol" || renamed.ItemCount != 2 {
		t.Fatalf("rename = %+v, %v", renamed, err)
	}
	if err := store.DeletePlaylist(ctx, other.ID, pl.ID); !errors.Is(err, music.ErrNotFound) {
		t.Fatalf("other user deleted: %v", err)
	}
	if err := store.DeletePlaylist(ctx, owner.ID, pl.ID); err != nil {
		t.Fatal(err)
	}
	var left int
	if err := db.QueryRow(ctx, `select count(*) from music_playlist_items where playlist_id = $1`, pl.ID).Scan(&left); err != nil || left != 0 {
		t.Fatalf("items left after delete: %d, %v", left, err)
	}
}
