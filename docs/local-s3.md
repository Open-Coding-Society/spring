# Test S3 on Your Computer
How to run Spring with a local stand-in for AWS S3, send a group message, see it land, read the logs, and clean up.
- permalink: /spring/local-s3/

Spring keeps group chat messages, shared files and handed-in homework files in AWS S3. RustFS is a small server that answers the same requests as S3, so you can test all of that with no AWS account and no real data. Direct messages don't use S3; they are in the database.

**Stay safe:** use only the made-up keys below. Never put the production bucket's name or real AWS keys in your `.env` for local testing.

## Start it

You need Docker (on Windows, Docker Desktop with WSL integration turned on). From the repository folder:

```bash
docker compose -f rustfs.yml up -d
```

This starts RustFS and creates a bucket named `my-bucket`. Both are only reachable from your own computer.

Put this in `.env`, replacing any `AWS_` lines already there:

```properties
AWS_BUCKET_NAME=my-bucket
AWS_ACCESS_KEY_ID=local-access-key
AWS_SECRET_ACCESS_KEY=local-secret-key-change-me
AWS_REGION=us-east-2
AWS_S3_ENDPOINT=http://localhost:9000

# Don't email group members about test messages
GROUP_CHAT_EMAIL_ENABLED=false

# Show each S3 upload and download, and each step of AI grading, in the log
logging.level.com.open.spring.mvc.S3uploads=debug
logging.level.com.open.spring.mvc.assignments.AssignmentAiGradingService=info
```

Then run `./mvnw spring-boot:run` and look for this line. If it isn't there, stop: Spring is not using RustFS.

```text
S3 files go to http://localhost:9000 (bucket my-bucket), not to AWS.
```

## Send a group message and see it land

1. Sign in and send a message in a group, from the Messages page or with steps 1 to 10 of [api/groups.http](../api/groups.http).
2. List what is in the bucket:

   ```bash
   docker compose -f rustfs.yml run --rm bucket "aws s3 ls s3://my-bucket --recursive"
   ```

3. Read the messages of one group, here CSA:

   ```bash
   docker compose -f rustfs.yml run --rm bucket "aws s3 cp s3://my-bucket/CSA/messages-images/messages.jsonl -"
   ```

You can also look around at <http://localhost:9001/rustfs/console/index.html>, signing in with the two keys above.

| What | Where in the bucket |
| --- | --- |
| Group messages and their images | `<group name>/messages-images/messages.jsonl` |
| Files shared in a group | `<group name>/shared-files/` |
| Handed-in homework files | `<uid or group id>/assignment-submissions/` |

## Check the logs

With the two `logging.level` lines above, a working upload and download look like this:

```text
S3 upload stored 32 bytes
S3 download read 32 bytes
```

To see a failure, stop RustFS with `docker compose -f rustfs.yml stop rustfs` and send another message. The page gets a 503 and the log says `Could not read the messages of group ...`. Start it again with `docker compose -f rustfs.yml start rustfs`; the earlier messages are still there.

## Test AI grading

Hand in a text file, such as a `.py` file, for an assignment that takes files. The log shows the file being stored, then read back for grading:

```text
AI grading started submission=1 interactive=true
S3 download read 32 bytes
AI grading content resolved submission=1 characters=32
```

Without an AI key it stops there with `reason=provider_failure`, which is enough to test the S3 part. To get a grade, add a key such as `GEMINI_API_KEY` to `.env`. The file's text then goes to that provider, so hand in made-up work.

## Clean up

Deleting a group in Spring leaves its files in the bucket. To delete everything in the local bucket and stop RustFS:

```bash
docker compose -f rustfs.yml down -v
```

Leave out `-v` to stop it and keep the files. Then remove the `AWS_` lines from `.env`, or Spring will keep trying to reach RustFS. Restart Spring after starting with an empty bucket, since it sets up each group's folder when it starts.

## Settings

| `.env` name | Meaning |
| --- | --- |
| `AWS_S3_ENDPOINT` | The S3 server to use. Blank means AWS, as in production. |
| `AWS_S3_PATH_STYLE_ACCESS` | `true` puts the bucket in the path (`localhost:9000/my-bucket`), `false` in front of the host. Blank picks `true` when there is an endpoint, so you don't need to set it. |

RustFS isn't AWS: it won't show problems with AWS permissions, billing or limits.
