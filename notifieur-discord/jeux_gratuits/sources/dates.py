from datetime import datetime, timezone


def parse_date(value):
    """Date ISO 8601 (« 2026-12-18T16:00:00.000Z ») → datetime avec fuseau ; None si absente ou illisible."""
    if not value or value == "N/A":
        return None
    try:
        date = datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError:
        return None
    return date if date.tzinfo else date.replace(tzinfo=timezone.utc)
