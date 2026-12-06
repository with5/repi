// Package store keeps the study materials and their playback settings in a
// JSON file.
package store

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

// Material is one piece of study text and where the user is in it.
type Material struct {
	ID      int       `json:"id"`
	Title   string    `json:"title"`
	Text    string    `json:"text"`
	Index   int       `json:"index"`  // sentence to continue from
	Mode    int       `json:"mode"`   // player.Mode
	Repeat  int       `json:"repeat"` // repetitions per sentence in RepeatEach
	Updated time.Time `json:"updated"`
	// Opened is when this device last moved the playback position. A phone
	// sync keeps whichever side opened the material later.
	Opened time.Time `json:"opened,omitzero"`
	Pinned bool      `json:"pinned,omitempty"`
	Tags   []string  `json:"tags,omitempty"`
}

// Settings are shared by all materials.
type Settings struct {
	Voice      string  `json:"voice"`             // for English material
	ZhVoice    string  `json:"zhVoice,omitempty"` // for Chinese material
	Speed      float64 `json:"speed"`
	HideText   bool    `json:"hideText"`
	LastOpened int     `json:"lastOpened"`
	// Favorites are the voices shown while reading, in the order added.
	Favorites []string `json:"favorites,omitempty"`
	// Translate shows the Chinese of the sentence under it on the big screen.
	Translate bool `json:"translate,omitempty"`
	// BigScreen shows the sentence being read in large type, BigFont its size.
	BigScreen bool `json:"bigScreen,omitempty"`
	BigFont   int  `json:"bigFont,omitempty"`
	// DailyGoal is the listening aimed for each day, in minutes; 0 means none.
	DailyGoal int `json:"dailyGoal,omitempty"`
	// Mirror makes the one-click Kokoro setup use mirrors in China.
	Mirror bool `json:"mirror,omitempty"`
}

type file struct {
	Settings  Settings    `json:"settings"`
	Materials []*Material `json:"materials"`
	Next      int         `json:"next"`
	// Listened is the time heard per local day ("2006-01-02"), in milliseconds.
	Listened map[string]int64 `json:"listened,omitempty"`
	// PerMaterial is the time heard per material ID, in milliseconds. It is
	// kept apart from Material so that saving a stale copy cannot reset it.
	PerMaterial map[int]int64 `json:"perMaterial,omitempty"`
	// Words are the saved words, oldest first.
	Words []*Word `json:"words,omitempty"`
	// Removed is when a headword was deleted. A sync brings the word back
	// only when the other side added or reviewed it after that.
	Removed map[string]time.Time `json:"removedWords,omitempty"`
}

// Store is safe for use from several goroutines.
type Store struct {
	path      string
	mu        sync.Mutex
	f         file
	lastStats time.Time  // last save caused by AddListen
	saveMu    sync.Mutex // one Save at a time: they share the temporary file
	// seen are material IDs this process has loaded or saved. gone are ones
	// it deleted. Absorb uses them so another process's new material is kept,
	// and a local delete is not undone by the copy still on disk.
	seen map[int]struct{}
	gone map[int]struct{}
}

// DefaultPath is materials.json inside DataDir.
func DefaultPath() string { return filepath.Join(DataDir(), "materials.json") }

// Open loads the store at path; a missing file gives an empty store.
func Open(path string) (*Store, error) {
	s := &Store{path: path}
	b, err := os.ReadFile(path)
	if os.IsNotExist(err) {
		return s, nil
	}
	if err != nil {
		return s, err
	}
	if err := json.Unmarshal(b, &s.f); err != nil {
		return s, err
	}
	for _, m := range s.f.Materials {
		s.note(m.ID)
		s.f.Next = max(s.f.Next, m.ID)
	}
	return s, nil
}

// Settings returns the shared settings.
func (s *Store) Settings() Settings {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.f.Settings
}

// SetSettings replaces the shared settings and saves.
func (s *Store) SetSettings(v Settings) error {
	s.mu.Lock()
	s.f.Settings = v
	s.mu.Unlock()
	return s.Save()
}

// List returns the materials, newest first, as copies.
func (s *Store) List() []Material {
	s.mu.Lock()
	defer s.mu.Unlock()
	out := make([]Material, 0, len(s.f.Materials))
	for i := len(s.f.Materials) - 1; i >= 0; i-- {
		out = append(out, *s.f.Materials[i])
	}
	return out
}

// Get returns the material with id.
func (s *Store) Get(id int) (Material, bool) {
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, m := range s.f.Materials {
		if m.ID == id {
			return *m, true
		}
	}
	return Material{}, false
}

// Add stores a new material and returns it with its ID. The ID is chosen
// after folding in whatever another process has saved, so two Repi processes
// do not hand out the same one.
func (s *Store) Add(m Material) Material {
	s.withFile(func() error {
		s.absorb()
		s.mu.Lock()
		s.f.Next = max(s.f.Next, maxID(s.f.Materials))
		s.f.Next++
		m.ID = s.f.Next
		m.Updated = time.Now()
		if m.Repeat < 1 {
			m.Repeat = 3
		}
		cp := m
		s.f.Materials = append(s.f.Materials, &cp)
		s.note(m.ID)
		s.mu.Unlock()
		return s.saveLocked()
	})
	return m
}

// AdoptText stores a text the phone asked the computer to read, when the
// library does not already have that exact text. The ID is what the pack
// records, so later progress sync can find the material.
func AdoptText(path, title, text string) (int, error) {
	text = strings.TrimSpace(text)
	if text == "" {
		return 0, fmt.Errorf("没有文字")
	}
	s, err := Open(path)
	if err != nil {
		return 0, err
	}
	var id int
	err = s.withFile(func() error {
		s.absorb()
		s.mu.Lock()
		for _, m := range s.f.Materials {
			if m.Text == text {
				id = m.ID
				s.mu.Unlock()
				return nil
			}
		}
		s.f.Next = max(s.f.Next, maxID(s.f.Materials))
		s.f.Next++
		m := &Material{ID: s.f.Next, Title: strings.TrimSpace(title), Text: text, Updated: time.Now(), Repeat: 3}
		s.f.Materials = append(s.f.Materials, m)
		s.note(m.ID)
		id = m.ID
		s.mu.Unlock()
		return s.saveLocked()
	})
	return id, err
}

// Update replaces the material with m.ID and saves.
func (s *Store) Update(m Material) {
	s.mu.Lock()
	for i, old := range s.f.Materials {
		if old.ID == m.ID {
			m.Updated = time.Now()
			s.f.Materials[i] = &m
		}
	}
	s.mu.Unlock()
	s.Save()
}

// SetPinned pins or unpins the material with id and saves.
func (s *Store) SetPinned(id int, pinned bool) {
	s.mu.Lock()
	for _, m := range s.f.Materials {
		if m.ID == id {
			m.Pinned = pinned
		}
	}
	s.mu.Unlock()
	s.Save()
}

// Delete removes the material with id.
func (s *Store) Delete(id int) {
	s.mu.Lock()
	kept := s.f.Materials[:0]
	for _, m := range s.f.Materials {
		if m.ID != id {
			kept = append(kept, m)
		}
	}
	s.f.Materials = kept
	delete(s.f.PerMaterial, id)
	s.markGone(id)
	s.mu.Unlock()
	s.Save()
}

// Absorb folds materials saved by another process into memory. It reports
// whether any new material arrived, so the window can redraw its list.
func (s *Store) Absorb() bool {
	var n int
	err := s.withFile(func() error {
		n = s.absorb()
		return nil
	})
	return err == nil && n > 0
}

// Save writes the file atomically. It merges words, playback positions and
// materials saved by another process, so this process does not write them
// back out.
func (s *Store) Save() error {
	return s.withFile(s.saveLocked)
}

// withFile holds the process lock and the file lock around fn.
func (s *Store) withFile(fn func() error) error {
	s.saveMu.Lock()
	defer s.saveMu.Unlock()
	if err := os.MkdirAll(filepath.Dir(s.path), 0o755); err != nil {
		return err
	}
	unlock, err := lockFile(s.path)
	if err != nil {
		return err
	}
	defer unlock()
	return fn()
}

// saveLocked writes the file. The caller holds the file lock.
func (s *Store) saveLocked() error {
	s.absorb()
	s.mu.Lock()
	b, err := json.MarshalIndent(s.f, "", "  ")
	s.mu.Unlock()
	if err != nil {
		return err
	}
	tmp := s.path + ".tmp"
	if err := os.WriteFile(tmp, b, 0o644); err != nil {
		return err
	}
	return os.Rename(tmp, s.path)
}

// absorb folds a newer on-disk copy into memory: words from both sides, a
// playback position whose Opened is later, and materials this process has
// not seen. Listening totals stay as this process counted them; the phone's
// time lives in a separate file. It returns how many materials were new.
func (s *Store) absorb() int {
	disk, err := readFile(s.path)
	if err != nil {
		return 0
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	s.f.Words = mergeWordList(s.f.Words, disk.Words)
	s.f.Removed = mergeRemoved(s.f.Removed, disk.Removed)
	s.f.Words = dropRemoved(s.f.Words, s.f.Removed)
	byID := make(map[int]*Material, len(s.f.Materials))
	for _, m := range s.f.Materials {
		byID[m.ID] = m
		s.note(m.ID)
	}
	added := 0
	for _, dm := range disk.Materials {
		if dm == nil {
			continue
		}
		if _, gone := s.gone[dm.ID]; gone {
			continue
		}
		if m, ok := byID[dm.ID]; ok {
			if dm.Opened.After(m.Opened) {
				m.Index, m.Opened = dm.Index, dm.Opened
			}
			continue
		}
		if _, seen := s.seen[dm.ID]; seen {
			continue
		}
		cp := *dm
		s.f.Materials = append(s.f.Materials, &cp)
		s.note(dm.ID)
		added++
	}
	if id := maxID(s.f.Materials); id > s.f.Next {
		s.f.Next = id
	}
	return added
}

func maxID(ms []*Material) int {
	n := 0
	for _, m := range ms {
		n = max(n, m.ID)
	}
	return n
}

func (s *Store) note(id int) {
	if s.seen == nil {
		s.seen = map[int]struct{}{}
	}
	s.seen[id] = struct{}{}
}

func (s *Store) markGone(id int) {
	if s.gone == nil {
		s.gone = map[int]struct{}{}
	}
	s.gone[id] = struct{}{}
	s.note(id)
}
