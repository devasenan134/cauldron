import base64
import hashlib
import unittest
from datetime import timedelta
from unittest.mock import patch

from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy.pool import StaticPool
from sqlmodel import Session, SQLModel, create_engine, select

from app import users
from app.auth import AuthError, user_for_token
from app.db import get_session
from app.mobile_auth import MobileLogin
from app.routes import mobile_auth


class MobileAuthTest(unittest.TestCase):
    def setUp(self):
        self.engine = create_engine("sqlite://", connect_args={"check_same_thread": False}, poolclass=StaticPool)
        SQLModel.metadata.create_all(self.engine)
        app = FastAPI()
        app.include_router(mobile_auth.router)

        def session_override():
            with Session(self.engine) as session:
                yield session

        app.dependency_overrides[get_session] = session_override
        self.client = TestClient(app)
        self.patches = [patch.object(mobile_auth, "GOOGLE_CLIENT_ID", "test-client"),
                        patch.object(users, "SIGNUP", "open"), patch.object(users, "blocked_emails", return_value=set())]
        for p in self.patches:
            p.start()
        self.verifier = "a" * 43

    def tearDown(self):
        for p in reversed(self.patches):
            p.stop()
        self.client.close()
        self.engine.dispose()

    def start(self):
        challenge = base64.urlsafe_b64encode(hashlib.sha256(self.verifier.encode()).digest()).decode().rstrip("=")
        response = self.client.post("/auth/mobile/start", json={"challenge": challenge})
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.headers["cache-control"], "no-store")
        flow = response.json()["flow_id"]
        config = self.client.get(f"/auth/mobile/{flow}").json()
        self.assertEqual(config["client_id"], "test-client")
        return flow, config["nonce"]

    def complete(self, flow, nonce):
        with patch.object(mobile_auth, "verify_google", return_value={"email": "cook@example.com", "name": "Cook", "nonce": nonce}):
            return self.client.post("/auth/mobile/complete", json={"flow_id": flow, "credential": "google-token"})

    def test_one_use_code_bound_to_app_verifier(self):
        flow, nonce = self.start()
        result = self.complete(flow, nonce)
        self.assertEqual(result.status_code, 200)
        code = result.json()["code"]
        with Session(self.engine) as session:
            row = session.get(MobileLogin, flow)
            self.assertNotEqual(row.completion_hash, code)
        body = {"flow_id": flow, "code": code, "verifier": "b" * 43}
        self.assertEqual(self.client.post("/auth/mobile/exchange", json=body).status_code, 400)
        body["verifier"] = self.verifier
        response = self.client.post("/auth/mobile/exchange", json=body)
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json()["email"], "cook@example.com")
        with Session(self.engine) as session:
            self.assertEqual(user_for_token(session, response.json()["token"]).email, "cook@example.com")
        self.assertEqual(self.client.post("/auth/mobile/exchange", json=body).status_code, 400)
        self.assertEqual(self.complete(flow, nonce).status_code, 410)

    def test_rejects_bad_nonce_token_and_blocked_account(self):
        flow, nonce = self.start()
        self.assertEqual(self.complete(flow, "wrong").status_code, 403)
        with patch.object(mobile_auth, "verify_google", side_effect=AuthError("invalid")):
            self.assertEqual(self.client.post("/auth/mobile/complete", json={"flow_id": flow, "credential": "bad"}).status_code, 403)
        with patch.object(mobile_auth, "may_sign_in", return_value=False):
            self.assertEqual(self.complete(flow, nonce).status_code, 403)
        self.assertEqual(self.complete(flow, nonce).status_code, 200)

    def test_rechecks_access_on_exchange(self):
        flow, nonce = self.start()
        code = self.complete(flow, nonce).json()["code"]
        with patch.object(users, "blocked_emails", return_value={"cook@example.com"}):
            response = self.client.post("/auth/mobile/exchange", json={"flow_id": flow, "code": code, "verifier": self.verifier})
            self.assertEqual(response.status_code, 403)

    def test_expiry_and_input_validation(self):
        self.assertEqual(self.client.post("/auth/mobile/start", json={"challenge": "bad"}).status_code, 422)
        flow, nonce = self.start()
        with Session(self.engine) as session:
            row = session.exec(select(MobileLogin).where(MobileLogin.id == flow)).one()
            row.expires_at -= timedelta(minutes=10)
            session.add(row)
            session.commit()
        self.assertEqual(self.client.get(f"/auth/mobile/{flow}").status_code, 410)
        self.assertEqual(self.complete(flow, nonce).status_code, 410)
