// Package souls compares two explicitly shared listening profiles. It does
// not know about Party sessions, accounts, listening dates or raw history.
package souls

import (
	"errors"
	"math"
	"sort"
	"strings"
)

const (
	MaxTracks = 100
	MaxArtists = 100
	MaxPlaylist = 50
)

type Track struct {
	ID string `json:"id"`
	Title string `json:"title"`
	Artist string `json:"artist"`
	Artwork string `json:"artwork,omitempty"`
	Weight int64 `json:"weight"`
}

type Artist struct {
	Name string `json:"name"`
	Artwork string `json:"artwork,omitempty"`
	Weight int64 `json:"weight"`
}

type Profile struct {
	Name string `json:"name"`
	Tracks []Track `json:"tracks"`
	Artists []Artist `json:"artists"`
}

type PlaylistTrack struct {
	Track
	Source string `json:"source"` // both, first, second
}

type Match struct {
	Percent int `json:"percent"`
	Song *Track `json:"song,omitempty"`
	Artist *Artist `json:"artist,omitempty"`
	Playlist []PlaylistTrack `json:"playlist"`
}

func normalized(s string) string {
	return strings.ToLower(strings.Join(strings.Fields(s), " "))
}

func trackKey(t Track) string {
	// Match catalog identities first; metadata-only matches risk treating a
	// remix or cover as the same recording.
	return strings.TrimSpace(t.ID)
}

func artistKey(a Artist) string { return normalized(a.Name) }

func trackMap(p Profile) map[string]Track {
	m := make(map[string]Track)
	for _, t := range p.Tracks {
		k := trackKey(t)
		if k == "" || t.Weight <= 0 { continue }
		if old, ok := m[k]; !ok || t.Weight > old.Weight { m[k] = t }
	}
	return m
}

func artistMap(p Profile) map[string]Artist {
	m := make(map[string]Artist)
	for _, a := range p.Artists {
		k := artistKey(a)
		if k == "" || a.Weight <= 0 { continue }
		if old, ok := m[k]; !ok || a.Weight > old.Weight { m[k] = a }
	}
	return m
}

func weights[T any](m map[string]T, weight func(T) int64) map[string]float64 {
	result := make(map[string]float64, len(m))
	var total float64
	for _, v := range m { total += float64(weight(v)) }
	if total == 0 { return result }
	for k, v := range m { result[k] = float64(weight(v)) / total }
	return result
}

// overlap is the shared mass of two normalized taste distributions. Identical
// distributions score 1; completely disjoint ones score 0. Relative listening
// matters, not how many hours one person had available.
func overlap(a, b map[string]float64) float64 {
	var result float64
	keys := make([]string, 0, len(a))
	for k := range a { keys = append(keys, k) }
	sort.Strings(keys)
	for _, k := range keys { result += math.Min(a[k], b[k]) }
	return math.Min(1, result)
}

func commonKeys(a, b map[string]float64) []string {
	keys := make([]string, 0)
	for k := range a { if b[k] > 0 { keys = append(keys, k) } }
	sort.Slice(keys, func(i, j int) bool {
		x, y := math.Min(a[keys[i]], b[keys[i]]), math.Min(a[keys[j]], b[keys[j]])
		if x == y { return keys[i] < keys[j] }
		return x > y
	})
	return keys
}

func exclusiveKeys(a, b map[string]float64) []string {
	keys := make([]string, 0)
	for k := range a { if b[k] == 0 { keys = append(keys, k) } }
	sort.Slice(keys, func(i,j int) bool {
		if a[keys[i]] == a[keys[j]] { return keys[i] < keys[j] }
		return a[keys[i]] > a[keys[j]]
	})
	return keys
}

func publicTrack(t Track) Track { t.Weight = 0; return t }
func publicArtist(a Artist) Artist { a.Weight = 0; return a }

// bestKey is what "matches the two of them most": the item they share most
// (the larger of the two smaller shares), or, when they share nothing, the one
// with the most combined weight across both tastes — so the story always has
// an answer derived from both listeners.
func bestKey(a, b map[string]float64) string {
	if common := commonKeys(a, b); len(common) > 0 { return common[0] }
	best, bestWeight := "", -1.0
	keys := make([]string, 0, len(a)+len(b))
	seen := map[string]bool{}
	for k := range a { if !seen[k] { seen[k] = true; keys = append(keys, k) } }
	for k := range b { if !seen[k] { seen[k] = true; keys = append(keys, k) } }
	sort.Strings(keys)
	for _, k := range keys {
		if w := a[k] + b[k]; w > bestWeight { best, bestWeight = k, w }
	}
	return best
}

// PlaylistShares splits MaxPlaylist between shared tracks and each listener's
// own, following compatibility: 10 shared at 0%, 40 at 100%, the rest split
// evenly. Exported for tests.
func PlaylistShares(percent int) (both, first, second int) {
	if percent < 0 { percent = 0 }
	if percent > 100 { percent = 100 }
	both = 10 + int(math.Round(float64(percent)*30/100))
	rest := MaxPlaylist - both
	first = rest / 2
	second = rest - first
	return
}

// Compare yields a symmetric compatibility score and shared highlights.
// An empty history is not a zero-percent match: it is insufficient data.
// The playlist mixes shared tracks with each listener's own in proportions
// that follow the score (see PlaylistShares); a group that runs short hands
// its places to the others, and the three are woven together.
func Compare(first, second Profile) (Match, error) {
	if len(first.Tracks) > MaxTracks || len(second.Tracks) > MaxTracks ||
		len(first.Artists) > MaxArtists || len(second.Artists) > MaxArtists {
		return Match{}, errors.New("profile exceeds limits")
	}
	at, bt := trackMap(first), trackMap(second)
	aa, ba := artistMap(first), artistMap(second)
	if len(at) == 0 || len(bt) == 0 {
		return Match{}, errors.New("both listeners need listening history")
	}
	tw := func(t Track) int64 { return t.Weight }
	aw := func(a Artist) int64 { return a.Weight }
	x, y := weights(at, tw), weights(bt, tw)
	u, v := weights(aa, aw), weights(ba, aw)
	score := overlap(x,y)
	if len(u) > 0 && len(v) > 0 { score = 0.4*score + 0.6*overlap(u,v) }
	result := Match{Percent: int(math.Round(100*score)), Playlist: make([]PlaylistTrack, 0, MaxPlaylist)}
	if k := bestKey(x, y); k != "" {
		t, ok := at[k]; if !ok { t = bt[k] }
		t = publicTrack(t); result.Song = &t
	}
	if k := bestKey(u, v); k != "" {
		a, ok := aa[k]; if !ok { a = ba[k] }
		a = publicArtist(a); result.Artist = &a
	}

	common, left, right := commonKeys(x,y), exclusiveKeys(x,y), exclusiveKeys(y,x)
	wantBoth, wantFirst, wantSecond := PlaylistShares(result.Percent)
	nb, nf, ns := min(wantBoth, len(common)), min(wantFirst, len(left)), min(wantSecond, len(right))
	// Hand unused places to whichever groups still have tracks, shared first.
	for spare := MaxPlaylist - nb - nf - ns; spare > 0; {
		moved := false
		if nb < len(common) && spare > 0 { nb++; spare--; moved = true }
		if nf < len(left) && spare > 0 { nf++; spare--; moved = true }
		if ns < len(right) && spare > 0 { ns++; spare--; moved = true }
		if !moved { break }
	}
	groups := []struct{ keys []string; n int; source string; from map[string]Track }{
		{common, nb, "both", at}, {left, nf, "first", at}, {right, ns, "second", bt},
	}
	// Weave by proportion: each step takes from the group furthest behind its share.
	used := make([]int, len(groups))
	total := nb + nf + ns
	for len(result.Playlist) < total {
		pick, lag := -1, 2.0
		for g := range groups {
			if used[g] >= groups[g].n { continue }
			if r := float64(used[g]) / float64(groups[g].n); r < lag { pick, lag = g, r }
		}
		if pick < 0 { break }
		g := groups[pick]
		result.Playlist = append(result.Playlist, PlaylistTrack{publicTrack(g.from[g.keys[used[pick]]]), g.source})
		used[pick]++
	}
	return result, nil
}
