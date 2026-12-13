package souls

import "testing"

func profile(ids ...string) Profile {
	p := Profile{}
	for _, id := range ids {
		p.Tracks = append(p.Tracks, Track{ID:id, Title:id, Artist:id, Weight:10})
		p.Artists = append(p.Artists, Artist{Name:id, Weight:10})
	}
	return p
}

func TestIdenticalAndDisjoint(t *testing.T) {
	a := profile("a","b")
	b := profile("a","b")
	b.Tracks[0].Weight = 20; b.Tracks[1].Weight = 20
	b.Artists[0].Weight = 20; b.Artists[1].Weight = 20
	m, err := Compare(a,b)
	if err != nil || m.Percent != 100 || m.Song == nil || m.Artist == nil { t.Fatalf("identical: %+v %v",m,err) }
	m, err = Compare(a,profile("c","d"))
	// Nothing shared is 0%, yet the story still names a song and an artist
	// drawn from both tastes rather than coming up empty.
	if err != nil || m.Percent != 0 || m.Song == nil || m.Artist == nil { t.Fatalf("disjoint: %+v %v",m,err) }
}

func TestMixAndSymmetricScore(t *testing.T) {
	a,b := profile("shared","a"),profile("shared","b")
	m,err := Compare(a,b)
	reverse,_ := Compare(b,a)
	if err != nil || m.Percent != 50 || reverse.Percent != m.Percent || len(m.Playlist) != 3 { t.Fatalf("match: %+v %v",m,err) }
	if m.Playlist[0].Source != "both" || m.Playlist[1].Source != "first" || m.Playlist[2].Source != "second" { t.Fatalf("playlist: %+v",m.Playlist) }
	for _, row := range m.Playlist { if row.Weight != 0 { t.Fatal("private weights leaked") } }
}

func TestSharedArtistWithoutSharedTrack(t *testing.T) {
	a,b := profile("a"),profile("b")
	a.Artists = []Artist{{Name:"Same Artist",Weight:20}}
	b.Artists = []Artist{{Name:" same  artist ",Weight:30}}
	m,err := Compare(a,b)
	if err != nil || m.Percent != 60 || m.Artist == nil || m.Song == nil { t.Fatalf("match: %+v %v",m,err) }
	if m.Artist.Name != "Same Artist" { t.Fatalf("shared artist must win: %+v", m.Artist) }
}

func TestEmptyHistory(t *testing.T) {
	if _,err := Compare(Profile{},profile("a")); err == nil { t.Fatal("empty history must not be scored") }
}

func many(prefix string, n int) []string {
	ids := make([]string, n)
	for i := range ids { ids[i] = prefix + string(rune('A'+i%26)) + string(rune('a'+i/26)) }
	return ids
}

func TestPlaylistFollowsCompatibility(t *testing.T) {
	for _, c := range []struct{ percent, both, solo int }{{0, 10, 20}, {50, 25, 12}, {100, 40, 5}} {
		b, f, s := PlaylistShares(c.percent)
		if b != c.both || f < c.solo || s < c.solo || b+f+s != MaxPlaylist { t.Fatalf("%d%%: %d %d %d", c.percent, b, f, s) }
	}
	shared := many("s", 40)
	a := profile(append(append([]string{}, shared...), many("x", 60)...)...)
	b := profile(append(append([]string{}, shared...), many("y", 60)...)...)
	m, err := Compare(a, b)
	if err != nil || len(m.Playlist) != MaxPlaylist { t.Fatalf("full playlist: %d %v", len(m.Playlist), err) }
	count := map[string]int{}
	seen := map[string]bool{}
	for _, row := range m.Playlist {
		count[row.Source]++
		if seen[row.ID] { t.Fatalf("duplicate %s", row.ID) }
		seen[row.ID] = true
	}
	want, f, s := PlaylistShares(m.Percent)
	if count["both"] != want || count["first"] != f || count["second"] != s { t.Fatalf("mix %v for %d%%", count, m.Percent) }
}

func TestShortGroupsHandOverTheirPlaces(t *testing.T) {
	a := profile(append([]string{"shared"}, many("x", 80)...)...)
	b := profile("shared", "only")
	m, err := Compare(a, b)
	if err != nil || len(m.Playlist) != MaxPlaylist { t.Fatalf("len %d %v", len(m.Playlist), err) }
}
