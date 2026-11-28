"""Check links from the operation catalogue into the public reference tables."""
import csv
import json
from pathlib import Path


ROOT = Path(__file__).resolve().parent.parent


def table(name):
    with (ROOT / "data" / name).open(encoding="utf-8-sig", newline="") as source:
        return list(csv.DictReader(source))


def index(rows, key):
    result = {row[key]: row for row in rows}
    assert len(result) == len(rows), f"duplicate {key}"
    return result


def main():
    catalogue = json.loads((ROOT / "agent-api/catalog.json").read_bytes())
    objects = index(catalogue["objects"], "objectId")
    abilities = index(catalogue["abilities"], "abilityId")
    states = index(catalogue["states"], "stateId")
    bindings = index(catalogue["bindings"], "bindingId")
    units = {r["object_id"]: r["native_id"] for r in table("units.csv")}
    assert {key: row["nativeType"] for key, row in objects.items()} == units
    relations = {r["relation_id"] for name in ("tech_relations.csv", "transformations.csv") for r in table(name)}
    for row in bindings.values():
        assert row["objectId"] in objects and row["abilityId"] in abilities
        assert all(states[s]["objectId"] == row["objectId"] for s in row["stateIds"])
        assert set(row["relationIds"]) <= relations
        assert row["assessment"] in {"runtime_evaluation_required", "restricted_in_recorded_context"}
        assert set(row["observation"]) == {"visible", "available", "locked"}
        assert set(row["observation"].values()) <= {"true", "false", "unknown"}
        if "native_player_cancel_denied" in row["restrictions"]:
            assert row["observation"]["available"] == "unknown", row["bindingId"]
    assert {r["objectId"] for r in bindings.values()} == set(objects)
    print(f"PASS {len(objects)} objects / {len(states)} states / {len(abilities)} abilities / {len(bindings)} bindings")


if __name__ == "__main__":
    main()
