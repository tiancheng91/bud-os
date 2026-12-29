// Command packprofile validates the source YAML before generating the Android asset.
package main

import (
	"encoding/json/v2"
	"log"
	"os"

	"bud/config"
)

func main() {
	if len(os.Args) != 3 {
		log.Fatal("usage: packprofile source.yaml destination.json")
	}
	raw, err := os.ReadFile(os.Args[1])
	if err != nil {
		log.Fatal(err)
	}
	cfg, err := config.Parse(raw)
	if err != nil {
		log.Fatal(err)
	}
	data, err := json.Marshal(cfg)
	if err != nil {
		log.Fatal(err)
	}
	if err = os.WriteFile(os.Args[2], data, 0644); err != nil {
		log.Fatal(err)
	}
}
