# Match night

For one event (a slug such as `demo-day`), mentors rank capstone teams and each team ranks mentors; staff read
a stable proposal and confirm pairs, which approves each mentor for the team through the Capstone mentor
approval that already exists, so the mentor joins the team's group chat. Everything is in
`mvc/capstone/matching/`; Pages' page is `/capstone/match/?event=<slug>`.

## Sheets

`PUT /api/matching/{event}/sheet {project?, ranking}`: a mentor ranks projects (permalinks from
`data/capstone_groups.json`); a student ranks mentor uids for their own team (`project`, checked against the
team's group). At most `matching.max-ranked` entries, no repeats. `GET .../sheet?project=` reads one's own (or
one's team's). `GET .../candidates` lists the teams and mentors. Event slugs are `[a-z0-9][a-z0-9-]{0,63}`.

Refusals: 400 `BAD_EVENT`, `TOO_MANY_RANKED`, `DUPLICATE_RANKING`, `UNKNOWN_TEAM`, `UNKNOWN_MENTOR`,
`PROJECT_REQUIRED`; 403 `NOT_A_PARTICIPANT` (teachers and admins don't rank), `NOT_ON_THE_TEAM`.

## The proposal: `StableMatch`

`GET .../proposal` (staff, 403 `NOT_STAFF`). Deferred acceptance with teams proposing: each team asks the
mentors it ranked, best first; a mentor keeps the teams they rank best, up to `matching.mentor-capacity`. A pair
forms only when both ranked each other, except that a mentor who sent no sheet takes any team. A team that sent
no sheet is listed as unmatched. No team and mentor in the result would both rather have each other.

## Confirm

`POST .../confirm {pairs: [{project, mentorUid}]}` (staff). Every pair is checked first (400 `UNKNOWN_TEAM`,
`UNKNOWN_MENTOR`, `NO_PAIRS`); then each goes through `CapstoneMatchApprovals`: the mentor's request for the
project (made for them if they had none), the staff approval (`PersonDetailsService.decideCapstoneRequest`), then
`CapstoneMentorGroups.addApprovedMentor`. A mentor who skipped or was denied that project is `refused`. Each
answer says `approved`, `already` or `refused`, with the team's group and any warning.

## Settings

| Property | Default | What it does |
|---|---|---|
| `matching.mentor-capacity` | `2` | teams one mentor may be matched with (1 to 10) |
| `matching.max-ranked` | `10` | the most entries one ranking may have (1 to 50) |
