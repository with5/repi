package store

import (
	"encoding/json"
	"os"
	"path/filepath"
	"time"
)

func jsonUnmarshal(b []byte, v any) error { return json.Unmarshal(b, v) }

// PhoneProgress is where a phone left a desktop material.
type PhoneProgress struct {
	ID     int       `json:"id"`
	Index  int       `json:"index"`
	Opened time.Time `json:"opened,omitzero"`
}

// PhoneStudy is what a phone sends to be merged into the desktop library.
type PhoneStudy struct {
	Device      string               `json:"device"`
	Progress    []PhoneProgress      `json:"progress"`
	Words       []Word               `json:"words"`
	Removed     map[string]time.Time `json:"removed,omitempty"`
	Listened    map[string]int64     `json:"listened,omitempty"`    // absolute ms per day, for this device
	PerMaterial map[int]int64        `json:"perMaterial,omitempty"` // absolute ms per desktop material
}

// StudyMaterial is one desktop material as the phone needs it for sync.
type StudyMaterial struct {
	ID     int       `json:"id"`
	Index  int       `json:"index"`
	Opened time.Time `json:"opened,omitzero"`
	Tags   []string  `json:"tags,omitempty"`
}

// StudyView is the merged study state returned to the phone.
type StudyView struct {
	Materials []StudyMaterial      `json:"materials"`
	Words     []Word               `json:"words"`
	Removed   map[string]time.Time `json:"removed,omitempty"`
}

// View is the study state, without changing it.
func (s *Store) View() StudyView {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.viewLocked()
}

func (s *Store) viewLocked() StudyView {
	mats := make([]StudyMaterial, 0, len(s.f.Materials))
	for i := len(s.f.Materials) - 1; i >= 0; i-- {
		m := s.f.Materials[i]
		mats = append(mats, StudyMaterial{ID: m.ID, Index: m.Index, Opened: m.Opened, Tags: m.Tags})
	}
	words := make([]Word, 0, len(s.f.Words))
	for i := len(s.f.Words) - 1; i >= 0; i-- {
		words = append(words, *s.f.Words[i])
	}
	var removed map[string]time.Time
	if len(s.f.Removed) > 0 {
		removed = make(map[string]time.Time, len(s.f.Removed))
		for k, t := range s.f.Removed {
			removed[k] = t
		}
	}
	return StudyView{Materials: mats, Words: words, Removed: removed}
}

// ApplyPhoneStudy merges a phone's report into the library at path and
// returns the result. Listening is kept per device, so sending the same
// totals again does not count them twice.
func ApplyPhoneStudy(path string, in PhoneStudy) (StudyView, error) {
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return StudyView{}, err
	}
	unlock, err := lockFile(path)
	if err != nil {
		return StudyView{}, err
	}
	defer unlock()
	s, err := Open(path)
	if err != nil {
		return StudyView{}, err
	}
	s.mu.Lock()
	s.f.Words = mergeWordList(s.f.Words, wordPtrs(in.Words))
	s.f.Removed = mergeRemoved(s.f.Removed, in.Removed)
	s.f.Words = dropRemoved(s.f.Words, s.f.Removed)
	for _, p := range in.Progress {
		if p.ID == 0 || p.Opened.IsZero() || p.Index < 0 {
			continue
		}
		for _, m := range s.f.Materials {
			if m.ID == p.ID && p.Opened.After(m.Opened) {
				m.Index, m.Opened = p.Index, p.Opened
			}
		}
	}
	view := s.viewLocked()
	s.mu.Unlock()
	if err := s.saveLocked(); err != nil {
		return StudyView{}, err
	}
	if err := applyPhoneListen(path, in.Device, in.Listened, in.PerMaterial); err != nil {
		return StudyView{}, err
	}
	return view, nil
}

func wordPtrs(ws []Word) []*Word {
	out := make([]*Word, len(ws))
	for i := range ws {
		w := ws[i]
		out[i] = &w
	}
	return out
}

func mergeWordList(a, b []*Word) []*Word {
	merged := mergeWords(deref(a), deref(b))
	return wordPtrs(merged)
}

func deref(ws []*Word) []Word {
	out := make([]Word, 0, len(ws))
	for _, w := range ws {
		if w != nil && wordKey(w.Word) != "" {
			out = append(out, *w)
		}
	}
	return out
}

// mergeWords keeps one record per headword. A reviewed word beats an
// unreviewed one; otherwise the later review wins, and two words nobody has
// reviewed keep the one saved first.
func mergeWords(a, b []Word) []Word {
	by := map[string]Word{}
	var order []string
	add := func(w Word) {
		k := wordKey(w.Word)
		if k == "" {
			return
		}
		old, ok := by[k]
		if !ok {
			by[k] = w
			order = append(order, k)
			return
		}
		by[k] = preferWord(old, w)
	}
	for _, w := range a {
		add(w)
	}
	for _, w := range b {
		add(w)
	}
	out := make([]Word, 0, len(order))
	for _, k := range order {
		out = append(out, by[k])
	}
	return out
}

func preferWord(a, b Word) Word {
	ar, br := !a.Reviewed.IsZero(), !b.Reviewed.IsZero()
	switch {
	case ar && br:
		if b.Reviewed.After(a.Reviewed) {
			return b
		}
		return a
	case br:
		return b
	case ar:
		return a
	default:
		if !b.Added.IsZero() && (a.Added.IsZero() || b.Added.Before(a.Added)) {
			return b
		}
		return a
	}
}

func mergeRemoved(a, b map[string]time.Time) map[string]time.Time {
	if len(a) == 0 && len(b) == 0 {
		return nil
	}
	out := map[string]time.Time{}
	for k, t := range a {
		out[wordKey(k)] = t
	}
	for k, t := range b {
		k = wordKey(k)
		if old, ok := out[k]; !ok || t.After(old) {
			out[k] = t
		}
	}
	return out
}

// dropRemoved removes words deleted later than they were added or reviewed,
// and forgets a deletion that a later save superseded.
func dropRemoved(words []*Word, removed map[string]time.Time) []*Word {
	if len(removed) == 0 {
		return words
	}
	out := words[:0]
	for _, w := range words {
		t, ok := removed[wordKey(w.Word)]
		if ok && !w.Reviewed.After(t) && !w.Added.After(t) {
			continue
		}
		if ok {
			delete(removed, wordKey(w.Word))
		}
		out = append(out, w)
	}
	if len(removed) == 0 {
		// leave the map; the caller holds it on the file struct
	}
	return out
}

// phoneListenFile is the absolute listening each phone has reported. The
// desktop adds it on top of its own totals and never writes over it.
type phoneListenFile struct {
	Devices map[string]phoneDevice `json:"devices,omitempty"`
}

type phoneDevice struct {
	Days      map[string]int64 `json:"days,omitempty"`
	Materials map[int]int64    `json:"materials,omitempty"`
}

func phoneListenPath(storePath string) string {
	return filepath.Join(filepath.Dir(storePath), "phone-listen.json")
}

func readPhoneListen(storePath string) phoneListenFile {
	b, err := os.ReadFile(phoneListenPath(storePath))
	if err != nil {
		return phoneListenFile{}
	}
	var f phoneListenFile
	if json.Unmarshal(b, &f) != nil {
		return phoneListenFile{}
	}
	return f
}

func applyPhoneListen(storePath, device string, days map[string]int64, mats map[int]int64) error {
	if device == "" || (len(days) == 0 && len(mats) == 0) {
		return nil
	}
	f := readPhoneListen(storePath)
	if f.Devices == nil {
		f.Devices = map[string]phoneDevice{}
	}
	d := f.Devices[device]
	if d.Days == nil {
		d.Days = map[string]int64{}
	}
	if d.Materials == nil {
		d.Materials = map[int]int64{}
	}
	for day, abs := range days {
		if abs > d.Days[day] {
			d.Days[day] = abs
		}
	}
	for id, abs := range mats {
		if id != 0 && abs > d.Materials[id] {
			d.Materials[id] = abs
		}
	}
	f.Devices[device] = d
	b, err := json.MarshalIndent(f, "", "  ")
	if err != nil {
		return err
	}
	tmp := phoneListenPath(storePath) + ".tmp"
	if err := os.WriteFile(tmp, b, 0o644); err != nil {
		return err
	}
	return os.Rename(tmp, phoneListenPath(storePath))
}

func phoneDayTotals(storePath string) map[string]int64 {
	out := map[string]int64{}
	for _, d := range readPhoneListen(storePath).Devices {
		for day, ms := range d.Days {
			if ms > 0 {
				out[day] += ms
			}
		}
	}
	return out
}

func phoneMaterialTotals(storePath string) map[int]int64 {
	out := map[int]int64{}
	for _, d := range readPhoneListen(storePath).Devices {
		for id, ms := range d.Materials {
			if ms > 0 {
				out[id] += ms
			}
		}
	}
	return out
}
