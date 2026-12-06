package store

import (
	"fmt"
	"os"
	"time"
)

// lockFile is an exclusive lock so the desktop app and `repi serve` do not
// write materials.json at the same time. A lock left by a crash is taken
// after a short while.
func lockFile(path string) (func(), error) {
	name := path + ".lock"
	deadline := time.Now().Add(8 * time.Second)
	for {
		f, err := os.OpenFile(name, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0o644)
		if err == nil {
			return func() { f.Close(); os.Remove(name) }, nil
		}
		if fi, statErr := os.Stat(name); statErr == nil && time.Since(fi.ModTime()) > 15*time.Second {
			os.Remove(name)
			continue
		}
		if time.Now().After(deadline) {
			return nil, fmt.Errorf("资料库正被另一个 Repi 使用")
		}
		time.Sleep(20 * time.Millisecond)
	}
}

func readFile(path string) (file, error) {
	b, err := os.ReadFile(path)
	if err != nil {
		return file{}, err
	}
	var f file
	err = jsonUnmarshal(b, &f)
	return f, err
}
