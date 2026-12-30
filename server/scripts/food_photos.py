"""Give recipes already imported from videos a photo of the food instead of the video's cover.

Gemini watches each video again, which counts toward the key's quota, so it does a few at a time.
Photos people added themselves are left alone. Without --write it only lists what it would do.

    uv run python scripts/food_photos.py                     # list them
    uv run python scripts/food_photos.py --write --limit 10  # do ten
"""
import argparse
import sys
from pathlib import Path

from sqlmodel import Session, col, select

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from app import food_photo, importer  # noqa: E402
from app.db import engine, init_db  # noqa: E402
from app.models import Recipe  # noqa: E402


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--write", action="store_true", help="do it, rather than list")
    parser.add_argument("--limit", type=int, default=10, help="how many at most (default 10)")
    args = parser.parse_args()
    init_db()
    with Session(engine) as session:
        todo = [r for r in session.exec(select(Recipe).where(col(Recipe.video_url).is_not(None)).order_by(Recipe.id))
                if food_photo.is_cover(r) and importer.platform(r.video_url) in ("youtube", "instagram")]
        print(f"{len(todo)} recipes show their video's cover.")
        for recipe in todo[:args.limit]:
            if not args.write:
                print(f"  {recipe.id}: {recipe.title}")
                continue
            job = importer.ImportJob(owner_id=recipe.owner_id, url=importer.clean_url(recipe.video_url), photo_for=recipe.id)
            session.add(job)
            session.commit()
            importer.run(job.id)
            session.refresh(job)
            print(f"  {recipe.id}: {recipe.title}: {'done' if job.status == 'done' else job.message}", flush=True)
            if "quota" in job.message.lower():
                break


if __name__ == "__main__":
    main()
