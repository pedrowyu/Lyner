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

// Compare yields a symmetric compatibility score and shared highlights.
// An empty history is not a zero-percent match: it is insufficient data.
// Playlist entries include shared tracks and alternating solo discoveries.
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
	common := commonKeys(x,y)
	if len(common) > 0 { t := publicTrack(at[common[0]]); result.Song = &t }
	if commonArtists := commonKeys(u,v); len(commonArtists) > 0 {
		a := publicArtist(aa[commonArtists[0]]); result.Artist = &a
	}
	left, right := exclusiveKeys(x,y), exclusiveKeys(y,x)
	// Reserve space for discoveries whenever they exist, even with a large
	// common catalogue. Then cycle through the three groups.
	for i := 0; len(result.Playlist) < MaxPlaylist && (i < len(common) || i < len(left) || i < len(right)); i++ {
		if i < len(common) { result.Playlist = append(result.Playlist, PlaylistTrack{publicTrack(at[common[i]]), "both"}) }
		if i < len(left) && len(result.Playlist) < MaxPlaylist { result.Playlist = append(result.Playlist, PlaylistTrack{publicTrack(at[left[i]]), "first"}) }
		if i < len(right) && len(result.Playlist) < MaxPlaylist { result.Playlist = append(result.Playlist, PlaylistTrack{publicTrack(bt[right[i]]), "second"}) }
	}
	return result, nil
}
