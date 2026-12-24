"""Encabezado de autorización con la clave de servicio de Firebase (secreto FIREBASE_SA), si está."""
import json, os

_session = None

def headers():
    global _session
    sa = os.environ.get("FIREBASE_SA")
    if not sa:
        return {}
    from google.oauth2 import service_account
    import google.auth.transport.requests as gr
    if _session is None:
        _session = service_account.Credentials.from_service_account_info(
            json.loads(sa), scopes=["https://www.googleapis.com/auth/datastore"])
    if not _session.valid:
        _session.refresh(gr.Request())
    return {"Authorization": "Bearer " + _session.token}
