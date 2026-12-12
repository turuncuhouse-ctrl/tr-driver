package sharedspace

import (
	"context"
	"errors"
	"os"
)

// Reader answers many read-only questions for one caller with a single grant
// lookup. The music library uses it to walk folders and to check saved
// favourites and playlist items without querying grants for every path.
//
// A Reader is a snapshot of the caller's grants at creation time; create a new
// one per request.
type Reader struct {
	s      *Service
	actor  Actor
	grants []UserGrant
}

// Reader loads the caller's grants once. A caller without any grant gets a
// Reader that refuses everything with ErrForbidden.
func (s *Service) Reader(ctx context.Context, actor Actor) (*Reader, error) {
	grants, err := s.grantsFor(ctx, actor)
	if err != nil && !errors.Is(err, ErrForbidden) {
		return nil, err
	}
	return &Reader{s: s, actor: actor, grants: grants}, nil
}

// List behaves exactly like Service.List for the Reader's caller.
func (r *Reader) List(rawPath string) (Listing, error) {
	rel, err := CleanRel(rawPath)
	if err != nil {
		return Listing{}, err
	}
	if !r.actor.IsAdmin() && r.actor.ID == "" {
		return Listing{}, ErrForbidden
	}
	return r.s.listWithGrants(r.actor, r.grants, rel)
}

// StatFile returns the canonical path and file info of a regular file the
// caller may read. It answers ErrForbidden before touching the disk when the
// caller has no read permission, so it never reveals whether a path exists.
func (r *Reader) StatFile(rawPath string) (string, os.FileInfo, error) {
	rel, err := CleanRel(rawPath)
	if err != nil {
		return "", nil, err
	}
	if rel == "" {
		return "", nil, ErrIsDir
	}
	if !r.actor.IsAdmin() && r.actor.ID == "" {
		return "", nil, ErrForbidden
	}
	if levelOf(r.actor, r.grants, rel) < LevelRead {
		return "", nil, ErrForbidden
	}
	info, err := r.s.tree.lstat(rel)
	if err != nil {
		return "", nil, err
	}
	if info.IsDir() {
		return "", nil, ErrIsDir
	}
	return rel, info, nil
}
