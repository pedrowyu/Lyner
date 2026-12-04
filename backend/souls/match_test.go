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
	if err != nil || m.Percent != 0 || m.Song != nil || m.Artist != nil { t.Fatalf("disjoint: %+v %v",m,err) }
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
	if err != nil || m.Percent != 60 || m.Artist == nil || m.Song != nil { t.Fatalf("match: %+v %v",m,err) }
}

func TestEmptyHistory(t *testing.T) {
	if _,err := Compare(Profile{},profile("a")); err == nil { t.Fatal("empty history must not be scored") }
}
