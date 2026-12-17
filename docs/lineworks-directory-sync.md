# LINE WORKS Directory Sync and OAuth

LINE WORKS Directory API users/orgunits are linked to existing internal employee/group records.
LINE WORKS is the source for directory profiles and organization structure. Local HR fields and leave history are preserved; groups absent from LINE WORKS are removed during sync.

## OAuth login

The login page supports LINE WORKS Authorization Code login. Register this exact callback URL in the LINE WORKS Developer Console:

`https://mountain-info.com/oauth/lineworks/callback`

Enable the `openid`, `profile`, and `email` scopes. After authentication, the server matches the LINE WORKS `sub` (user ID) or email to an existing employee and issues a local JWT using the existing employee number. Password login remains available.

OAuth only logs in existing employee records. Directory sync provisions unmatched users with an incomplete HR profile; birth date and join date must be completed before they can request leave.

## Environment

Set these values in production:

```bash
LINE_WORKS_ENABLED=true
LINE_WORKS_CLIENT_ID=...
LINE_WORKS_CLIENT_SECRET=...
LINE_WORKS_SERVICE_ACCOUNT=...
LINE_WORKS_PRIVATE_KEY="-----BEGIN PRIVATE KEY-----\n...\n-----END PRIVATE KEY-----"
LINE_WORKS_OAUTH_REDIRECT_URI="https://mountain-info.com/oauth/lineworks/callback"
```

The sync uses Service Account JWT authentication and read scopes for users, email/profile, groups, and orgunits.

## Manual Sync

Sync runs only when an administrator triggers it; there is no scheduled sync. Leaders and groups set in the admin screen stay as they are until the next manual sync, which applies LINE WORKS again.

Run from the admin settings screen or call:

```http
POST /api/v1/lineworks/sync/directory
Authorization: Bearer {adminAccessToken}
```

If credentials are missing or `LINE_WORKS_ENABLED=false`, the endpoint returns a disabled result without changing data.

## Production Schema

`application-prod.yml` uses `ddl-auto=validate`, so add these columns before deploying the entity changes:

```sql
ALTER TABLE employees
  ADD COLUMN line_works_user_id VARCHAR(100) NULL,
  ADD COLUMN line_works_external_key VARCHAR(100) NULL,
  ADD UNIQUE KEY uk_employees_line_works_user_id (line_works_user_id),
  ADD UNIQUE KEY uk_employees_line_works_external_key (line_works_external_key);

ALTER TABLE `groups`
  ADD COLUMN line_works_org_unit_id VARCHAR(100) NULL,
  ADD COLUMN line_works_external_key VARCHAR(100) NULL,
  ADD UNIQUE KEY uk_groups_line_works_org_unit_id (line_works_org_unit_id),
  ADD UNIQUE KEY uk_groups_line_works_external_key (line_works_external_key);
```

Leave approver snapshot and approval-exclusion memory (required before deploying the approver changes):

```sql
ALTER TABLE leaves
  ADD COLUMN first_approver_id BIGINT NULL,
  ADD COLUMN upper_approver_id BIGINT NULL;

CREATE TABLE approval_exclusions (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  line_works_org_unit_id VARCHAR(100) NULL,
  group_name VARCHAR(50) NOT NULL,
  created_at DATETIME(6) NOT NULL,
  updated_at DATETIME(6) NOT NULL
);
```

Existing leave requests get approvers filled from the current organization once at startup.

## Mapping Rules

- Existing employees are matched by LINE WORKS user ID, external key, employee number, or email. Their internal ID and employee number remain stable.
- Names, phonetic names, emails, primary departments, positions, and employment status are synchronized. Primary organization/team entries in `organizations[].orgUnits[]` take precedence over array order.
- Empty departments and positions clear old assignments. LINE WORKS identity keys are refreshed even for already linked records.
- New users with email addresses are provisioned with an incomplete HR profile. Birth date, join date, nationality, local job classification, and annual leave settings remain managed locally. Existing leave history is preserved.
- Existing employees absent from the returned directory are retained to preserve HR and leave history. The comparison reports them as unmatched; employee counts need not be identical.
- Groups are matched by orgunit ID, external key, or normalized name. New groups are created. Names, descriptions, display order, parent groups, leaders, and all direct memberships (including secondary memberships) follow LINE WORKS.
- Every member page is fetched. Leadership comes from members with `isManager=true`; absence of a manager clears the old leader.
- Groups absent from LINE WORKS, including local-only groups, and their membership links are removed. This also removes linked groups deleted remotely.
- Colors and `excludeFromApproval` remain managed locally. Exclusions are also remembered in `approval_exclusions` (by orgunit ID, then by normalized name once that orgunit no longer exists), so a group that is deleted and recreated by sync, or renamed, keeps its exclusion. Unsetting the flag in the admin screen forgets it.
- Sync runs in one transaction. Invalid API payloads abort the transaction.
- Use the comparison action after syncing to inspect remaining field differences, skipped memberships, and unmatched employees. The comparison includes cleared remote values.

## Leave policy

- New leave requests from a registered group leader or a senior position (`グループ長`, `部長`, `本部長`, `常務`, `専務`, `取締役`, `代表取締役`) are approved immediately. Ordinary employees still require a configured approver. Existing pending requests keep the normal approval flow.
- Request notifications copy the active `代表取締役`. Automatically approved requests notify the applicant and copy the president. If the president is already the recipient, no duplicate CC is added.
- Approvers are fixed when a request is submitted (`leaves.first_approver_id`, `upper_approver_id`). Later organization changes from sync do not move existing requests to a different approver; only new requests use the new organization.
- The applicant's group is the group named after their department; if no group matches, their direct group membership is used (the lowest group when they belong to several in one line).
- The server decides visibility and approval permission and returns them as `assignedToMe` and `canAct` on each leave; the frontend does not recompute the approval chain.
- The president and employees whose primary department or direct group membership starts with `営業` can read all leave requests. This read permission does not grant approval permission; only the designated approver can act.
