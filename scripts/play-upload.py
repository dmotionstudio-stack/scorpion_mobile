#!/usr/bin/env python3
"""Uploads an app bundle to Google Play and puts it on a track.

    play-upload.py <package name> <file.aab> <track> <release name>

The service account's JSON key comes from the environment (PLAY_JSON), never from a file in the repository. The track is internal,
alpha (closed testing), beta or production. When the app is still a draft in the Play Console, Google only takes a release as a
draft: the script then uploads again as a draft, and the release is started from the Play Console.
"""
import json
import os
import sys

import google_auth_httplib2
import httplib2
from google.oauth2 import service_account
from googleapiclient.discovery import build
from googleapiclient.errors import HttpError
from googleapiclient.http import MediaFileUpload

def main():
    package, bundle, track, name = sys.argv[1:5]

    credentials = service_account.Credentials.from_service_account_info(
        json.loads(os.environ["PLAY_JSON"]), scopes=["https://www.googleapis.com/auth/androidpublisher"]
    )
    # A long wait for each answer: the bundle is over a gigabyte, and the default of 60 seconds is too short for one piece of it.
    plain = httplib2.Http(timeout=900)
    # Google answers an unfinished piece of a big upload with 308 "Resume Incomplete": that is not a redirect (Google's own client switches it off too).
    plain.redirect_codes = plain.redirect_codes - {308}
    http = google_auth_httplib2.AuthorizedHttp(credentials, http=plain)
    service = build("androidpublisher", "v3", http=http, cache_discovery=False)
    edits = service.edits()


    def publish(status):
        edit_id = edits.insert(packageName=package, body={}).execute()["id"]
        request = edits.bundles().upload(
            packageName=package,
            editId=edit_id,
            media_body=MediaFileUpload(bundle, mimetype="application/octet-stream", resumable=True, chunksize=32 * 1024 * 1024),
        )
        response = None
        while response is None:
            progress, response = request.next_chunk(num_retries=5)
            if progress:
                print("uploaded %d%%" % int(progress.progress() * 100), flush=True)
        code = response["versionCode"]
        print("version code", code, flush=True)
        edits.tracks().update(
            packageName=package,
            editId=edit_id,
            track=track,
            body={"track": track, "releases": [{"name": name, "versionCodes": [str(code)], "status": status}]},
        ).execute()
        edits.commit(packageName=package, editId=edit_id).execute()
        return code


    def run(status):
        # Saving anything in the Play Console while the bundle is going up (it takes minutes) makes Google refuse the commit: start again with a new edit.
        for attempt in range(1, 4):
            try:
                return publish(status)
            except HttpError as error:
                if any(w in str(error).lower() for w in ("outside of this edit", "has expired")) and attempt < 3:
                    print("The edit was changed or expired during the upload: trying again with a new edit (%d of 3)" % (attempt + 1), flush=True)
                    continue
                raise

    try:
        code = run("completed")
        print("::notice title=Google Play::version code %s is on the %s track" % (code, track))
    except HttpError as error:
        text = str(error)
        if "draft" in text.lower():
            code = run("draft")
            print("::notice title=Google Play::version code %s is on the %s track as a DRAFT (the app is still a draft in the Play Console): open the release there and start the rollout" % (code, track))
        else:
            print("::error title=Google Play upload failed::" + text.replace("\n", " ")[:600])
            sys.exit(1)



try:
    main()
except SystemExit:
    raise
except Exception as error:
    # Whatever went wrong, say it on the run page (the message of an error never holds the key).
    print("::error title=Google Play upload failed::" + type(error).__name__ + ": " + " ".join(str(error).split())[:700])
    sys.exit(1)
