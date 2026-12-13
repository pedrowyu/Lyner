package souls

import (
	"encoding/json"
	"fmt"
	"math/rand"
	"os"
	"reflect"
	"testing"
)

// The Cloudflare deployment (site/lib/match.js) must score exactly like this
// package. Both test suites check the same fixture: Go here, JavaScript in
// site/test/parity.test.mjs. Regenerate with SOULS_WRITE_PARITY=1 go test.
const parityFile = "../../site/test/parity.json"

type parityCase struct {
	First  Profile `json:"first"`
	Second Profile `json:"second"`
	Want   Match   `json:"want"`
}

func randomProfile(r *rand.Rand, name string, pool int) Profile {
	p := Profile{Name: name}
	for _, i := range r.Perm(pool)[:1+r.Intn(min(pool, MaxTracks))] {
		id := fmt.Sprintf("t%03d", i)
		p.Tracks = append(p.Tracks, Track{ID: id, Title: "Song " + id, Artist: fmt.Sprintf("Artist %d", i%17), Weight: int64(1 + r.Intn(500000))})
	}
	for _, i := range r.Perm(17)[:r.Intn(17)] {
		p.Artists = append(p.Artists, Artist{Name: fmt.Sprintf(" artist  %d ", i), Weight: int64(1 + r.Intn(900000))})
	}
	return p
}

func TestParityFixture(t *testing.T) {
	if os.Getenv("SOULS_WRITE_PARITY") == "1" {
		r := rand.New(rand.NewSource(7))
		cases := []parityCase{}
		for i := 0; i < 36; i++ {
			pool := []int{5, 40, 150}[i%3]
			c := parityCase{First: randomProfile(r, "A", pool), Second: randomProfile(r, "B", pool)}
			m, err := Compare(c.First, c.Second)
			if err != nil { t.Fatal(err) }
			c.Want = m
			cases = append(cases, c)
		}
		data, _ := json.Marshal(cases)
		if err := os.WriteFile(parityFile, data, 0o644); err != nil { t.Fatal(err) }
	}
	data, err := os.ReadFile(parityFile)
	if err != nil { t.Skip("no parity fixture") }
	var cases []parityCase
	if err := json.Unmarshal(data, &cases); err != nil { t.Fatal(err) }
	for i, c := range cases {
		got, err := Compare(c.First, c.Second)
		if err != nil || !reflect.DeepEqual(got, c.Want) { t.Fatalf("case %d differs", i) }
	}
}
