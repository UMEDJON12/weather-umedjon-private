"""Upload the already published release files to the private Telegram forum."""
import asyncio
import hashlib
import logging
import os
import re
import subprocess
import sys
from pathlib import Path
from zipfile import ZipFile

from telethon import TelegramClient, functions, types
from telethon.sessions import StringSession


def release_files():
    if "VERIFIED_APK" in os.environ:
        apk = Path(os.environ["VERIFIED_APK"])
    else:
        apk, = Path(os.environ["APK_DIR"]).glob("*.apk")
    archive, = Path(os.environ["SOURCE_DIR"]).glob(
        os.environ.get("SOURCE_PATTERN", "*-Full-Source-PRIVATE.zip")
    )
    if apk.suffix != ".apk":
        raise ValueError("Expected an APK")
    for path in (apk, archive):
        if path.is_symlink() or not path.is_file() or not path.stat().st_size:
            raise ValueError("Invalid release file")
    with ZipFile(archive) as source:
        if not source.filelist or any(item.flag_bits & 1 for item in source.filelist):
            raise ValueError("Expected a plain source ZIP")
    return apk, archive


def version(apk):
    sdk = Path(os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT")
               or "/usr/local/lib/android/sdk")
    tools = list((sdk / "build-tools").glob("*/aapt2"))
    if os.getenv("BT"):
        tools.append(Path(os.environ["BT"]) / "aapt2")
    tools.append(Path("toolchain/sdk/android-15/aapt2"))
    aapt = next(path for path in tools if os.access(path, os.X_OK))
    badging = subprocess.check_output(
        [str(aapt), "dump", "badging", str(apk)], text=True,
        stderr=subprocess.DEVNULL, timeout=60, env={"PATH": os.environ["PATH"]},
    )
    package = next(line for line in badging.splitlines() if line.startswith("package:"))
    fields = dict(re.findall(r"(versionName|versionCode)='([^']+)'", package))
    return f"{fields['versionName']} ({int(fields['versionCode'])})"


async def destination(client, chat_id, topic_id, app):
    # A StringSession has no entity cache. Resolve the private peer via dialogs.
    async for dialog in client.iter_dialogs():
        if dialog.id == chat_id:
            group = dialog.entity
            break
    else:
        raise RuntimeError("Missing archive group")
    if not (group.megagroup and group.forum and not group.username and not group.usernames
            and group.title == "Сейф сборок UMEDJON" and group.admin_rights
            and group.admin_rights.other and not group.creator):
        raise RuntimeError("Unexpected forum")
    members = await client.get_participants(group, limit=3)
    if members.total != 2 or len(members) != 2 or not any(
        isinstance(m.participant, types.ChannelParticipantCreator) for m in members
    ):
        raise RuntimeError("Unexpected membership")
    result = await client(functions.messages.GetForumTopicsByIDRequest(group, [topic_id]))
    topic, = result.topics
    if topic_id <= 1 or topic.id != topic_id or topic.title != app or topic.closed:
        raise RuntimeError("Unexpected archive topic")
    return group


async def main():
    logging.disable(logging.CRITICAL)
    app = os.environ["APP_NAME"]
    chat_id = int(os.environ["TG_ARCHIVE_CHAT_ID"])
    topic_id = int(os.environ["TG_ARCHIVE_TOPIC_ID"])
    apk, archive = release_files()
    label = f"{app} {version(apk)}"
    digest = hashlib.sha256()
    with apk.open("rb") as data:
        for chunk in iter(lambda: data.read(1024 * 1024), b""):
            digest.update(chunk)
    run = (f"{os.environ['GITHUB_SERVER_URL']}/{os.environ['GITHUB_REPOSITORY']}"
           f"/actions/runs/{os.environ['GITHUB_RUN_ID']}")
    client = TelegramClient(
        StringSession(os.environ["TG_ARCHIVE_SESSION"]),
        int(os.environ["TG_ARCHIVE_API_ID"]), os.environ["TG_ARCHIVE_API_HASH"],
        receive_updates=False, connection_retries=2, request_retries=2,
    )
    try:
        await client.connect()
        if not await client.is_user_authorized():
            raise RuntimeError("Archive login expired")
        await destination(client, chat_id, topic_id, app)
        for path, mime, caption in (
            (apk, "application/vnd.android.package-archive",
             f"{label}\nSHA-256 {digest.hexdigest()}\n{run}"),
            (archive, "application/zip", f"{label} · Full Source PRIVATE\n{run}"),
        ):
            filename = path.name.replace("-full-source.zip", "-Full-Source-PRIVATE.zip")
            upload = await client.upload_file(str(path), file_name=filename)
            # Recheck access after the long upload, immediately before publishing.
            group = await destination(client, chat_id, topic_id, app)
            message = await client.send_file(
                group, upload, force_document=True, mime_type=mime,
                attributes=[types.DocumentAttributeFilename(filename)],
                caption=caption, parse_mode=None, reply_to=topic_id,
            )
            if not message or not message.document or message.document.size != path.stat().st_size:
                raise RuntimeError("File delivery not confirmed")
            print(f"Telegram delivery confirmed for {path.suffix}", flush=True)
    finally:
        await client.disconnect()


if __name__ == "__main__":
    try:
        asyncio.run(main())
    except Exception as error:
        # Never include RPC payloads, credentials, or session data in public logs.
        print(f"::warning::Telegram archive failed ({type(error).__name__})")
        sys.exit(1)
