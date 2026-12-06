package store

import (
	"path/filepath"
	"testing"
	"time"
)

func TestPhoneStudyMerge(t *testing.T) {
	path := filepath.Join(t.TempDir(), "materials.json")
	s, err := Open(path)
	if err != nil {
		t.Fatal(err)
	}
	s.Add(Material{Title: "A", Text: "Hello."})
	now := time.Date(2026, 12, 1, 9, 0, 0, 0, time.UTC)
	s.AddWord(Word{Word: "go", Sentence: "Go.", Added: now}, now)
	s.AddListen(now, 1, 2*time.Minute)

	later := now.Add(time.Hour)
	view, err := ApplyPhoneStudy(path, PhoneStudy{
		Device:      "phone-1",
		Progress:    []PhoneProgress{{ID: 1, Index: 4, Opened: later}},
		Words:       []Word{{Word: "run", Sentence: "Run.", Added: later, Due: later, Ease: startEase}},
		Listened:    map[string]int64{"2026-12-01": 5_000},
		PerMaterial: map[int]int64{1: 5_000},
	})
	if err != nil {
		t.Fatal(err)
	}
	if len(view.Words) != 2 {
		t.Fatalf("words = %+v", view.Words)
	}
	if view.Materials[0].Index != 4 {
		t.Fatalf("index = %+v", view.Materials[0])
	}

	again, _ := Open(path)
	m, ok := again.Get(1)
	if !ok || m.Index != 4 {
		t.Fatalf("stored index = %+v %v", m, ok)
	}
	day := again.Daily(now, 1)[0].Listened
	if day != 2*time.Minute+5*time.Second {
		t.Fatalf("day = %s", day)
	}
	if again.MaterialListened(1) != 2*time.Minute+5*time.Second {
		t.Fatalf("material = %s", again.MaterialListened(1))
	}

	// The same absolute totals are not added a second time.
	if _, err := ApplyPhoneStudy(path, PhoneStudy{
		Device: "phone-1", Listened: map[string]int64{"2026-12-01": 5_000},
	}); err != nil {
		t.Fatal(err)
	}
	again, _ = Open(path)
	if again.Daily(now, 1)[0].Listened != day {
		t.Fatalf("doubled: %s", again.Daily(now, 1)[0].Listened)
	}

	if _, err := ApplyPhoneStudy(path, PhoneStudy{
		Device: "phone-1", Listened: map[string]int64{"2026-12-01": 8_000}, PerMaterial: map[int]int64{1: 8_000},
	}); err != nil {
		t.Fatal(err)
	}
	again, _ = Open(path)
	if got := again.Daily(now, 1)[0].Listened; got != 2*time.Minute+8*time.Second {
		t.Fatalf("after more listening: %s", got)
	}

	// A desktop save must not drop the word the phone added.
	again.AddWord(Word{Word: "sit"}, now.Add(2*time.Hour))
	if len(again.Words()) != 3 {
		t.Fatalf("words after desktop save: %+v", again.Words())
	}

	// Deleting on the desktop stays deleted when the phone still has the old copy.
	again.RemoveWord("run")
	old := later
	if _, err := ApplyPhoneStudy(path, PhoneStudy{
		Device: "phone-1",
		Words:  []Word{{Word: "run", Sentence: "Run.", Added: old, Due: old}},
	}); err != nil {
		t.Fatal(err)
	}
	again, _ = Open(path)
	if again.HasWord("run") {
		t.Fatal("deleted word came back")
	}
	// Reviewed after the deletion, it comes back.
	if _, err := ApplyPhoneStudy(path, PhoneStudy{
		Device: "phone-1",
		Words:  []Word{{Word: "run", Added: old, Due: old, Reviewed: time.Now().Add(time.Minute)}},
	}); err != nil {
		t.Fatal(err)
	}
	again, _ = Open(path)
	if !again.HasWord("run") {
		t.Fatal("word reviewed after deletion did not come back")
	}
}

func TestProgressLaterOpenWins(t *testing.T) {
	path := filepath.Join(t.TempDir(), "materials.json")
	s, _ := Open(path)
	s.Add(Material{Title: "A", Text: "Hi."})
	desk := time.Date(2026, 12, 2, 8, 0, 0, 0, time.UTC)
	phone := desk.Add(-time.Hour)
	ApplyPhoneStudy(path, PhoneStudy{
		Device: "p", Progress: []PhoneProgress{{ID: 1, Index: 2, Opened: phone}},
	})
	ApplyPhoneStudy(path, PhoneStudy{
		Device: "p", Progress: []PhoneProgress{{ID: 1, Index: 9, Opened: desk}},
	})
	// An earlier report does not walk the position back.
	ApplyPhoneStudy(path, PhoneStudy{
		Device: "p", Progress: []PhoneProgress{{ID: 1, Index: 1, Opened: phone}},
	})
	s, _ = Open(path)
	m, _ := s.Get(1)
	if m.Index != 9 {
		t.Fatalf("index = %d", m.Index)
	}
}

func TestAdoptAndAbsorb(t *testing.T) {
	path := filepath.Join(t.TempDir(), "materials.json")
	desk, err := Open(path)
	if err != nil {
		t.Fatal(err)
	}
	old := desk.Add(Material{Title: "old", Text: "Old text."})

	id, err := AdoptText(path, "From the phone", "A new article.")
	if err != nil {
		t.Fatal(err)
	}
	again, err := AdoptText(path, "From the phone", "A new article.")
	if err != nil || again != id {
		t.Fatalf("second adopt %d err %v, want %d", again, err, id)
	}
	if n := len(desk.List()); n != 1 {
		t.Fatalf("desktop memory has %d materials before absorb", n)
	}
	if !desk.Absorb() {
		t.Fatal("absorb did not notice the phone's article")
	}
	got := desk.List()
	if len(got) != 2 || got[0].Title != "From the phone" || got[0].ID != id {
		t.Fatalf("list %+v", got)
	}
	// Saving the old position must not drop the article.
	old.Index = 2
	desk.Update(old)
	desk.Delete(id)
	left, err := Open(path)
	if err != nil {
		t.Fatal(err)
	}
	if l := left.List(); len(l) != 1 || l[0].ID != old.ID || l[0].Index != 2 {
		t.Fatalf("after delete %+v", l)
	}
}

func TestAddIDsDoNotCollide(t *testing.T) {
	path := filepath.Join(t.TempDir(), "materials.json")
	a, err := Open(path)
	if err != nil {
		t.Fatal(err)
	}
	b, err := Open(path)
	if err != nil {
		t.Fatal(err)
	}
	am := a.Add(Material{Title: "a", Text: "Alpha."})
	bm := b.Add(Material{Title: "b", Text: "Beta."})
	if am.ID == bm.ID {
		t.Fatalf("both got id %d", am.ID)
	}
	s, err := Open(path)
	if err != nil {
		t.Fatal(err)
	}
	if l := s.List(); len(l) != 2 {
		t.Fatalf("saved %+v", l)
	}
}

func TestPreferWord(t *testing.T) {
	early := time.Date(2026, 1, 1, 0, 0, 0, 0, time.UTC)
	late := early.Add(time.Hour)
	reviewed := preferWord(
		Word{Word: "go", Added: early, Reviewed: late},
		Word{Word: "go", Added: late},
	)
	if reviewed.Reviewed.IsZero() {
		t.Fatal("unreviewed copy beat a reviewed one")
	}
	first := preferWord(Word{Word: "Go", Added: late}, Word{Word: "go", Added: early, Sentence: "first"})
	if first.Sentence != "first" || first.Word != "go" {
		t.Fatalf("kept %+v", first)
	}
}
