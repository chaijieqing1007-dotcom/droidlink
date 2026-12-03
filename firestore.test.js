const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const crypto = require("node:crypto");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const HOST_UID = "host_alice";
const VIEWER_UID = "viewer_bob";
const STRANGER_UID = "stranger_eve";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function sha256(pin) {
  return pin ? crypto.createHash("sha256").update(pin, "utf8").digest("hex") : "";
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write rooms or candidates", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);
  await assertFails(unauthDb.collection("rooms").doc("phone-1").get());
  await assertFails(unauthDb.collection("rooms").get());
  await assertFails(
    unauthDb.collection("rooms").doc("phone-1").set({
      hostUid: HOST_UID,
      viewerUid: "",
      pinHash: "",
      viewerPinHash: "",
      offerSdp: "",
      answerSdp: "",
      status: "waiting",
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Host can create, reset, and publish offer while spoofed/ghost writes fail", async () => {
  const hostDb = testEnv.authenticatedContext(HOST_UID).firestore();
  const now = new Date(Date.now() - 5000);
  const pinHash = sha256("1234");

  await assertSucceeds(
    hostDb.collection("rooms").doc("phone-1").set({
      hostUid: HOST_UID,
      viewerUid: "",
      pinHash,
      viewerPinHash: "",
      offerSdp: "",
      answerSdp: "",
      status: "waiting",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Spoofed hostUid fails
  await assertFails(
    hostDb.collection("rooms").doc("phone-2").set({
      hostUid: STRANGER_UID,
      viewerUid: "",
      pinHash: "",
      viewerPinHash: "",
      offerSdp: "",
      answerSdp: "",
      status: "waiting",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Ghost field fails
  await assertFails(
    hostDb.collection("rooms").doc("phone-3").set({
      hostUid: HOST_UID,
      viewerUid: "",
      pinHash: "",
      viewerPinHash: "",
      offerSdp: "",
      answerSdp: "",
      status: "waiting",
      isAdmin: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Recreating existing room via set() hits update rule and fails createdAt check -> fallback get() + update() succeeds
  await assertFails(
    hostDb.collection("rooms").doc("phone-1").set({
      hostUid: HOST_UID,
      viewerUid: "",
      pinHash,
      viewerPinHash: "",
      offerSdp: "",
      answerSdp: "",
      status: "waiting",
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertSucceeds(hostDb.collection("rooms").doc("phone-1").get());

  // Host reset preserves createdAt
  await assertSucceeds(
    hostDb.collection("rooms").doc("phone-1").update({
      viewerUid: "",
      viewerPinHash: "",
      pinHash,
      offerSdp: "",
      answerSdp: "",
      status: "waiting",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("PIN-protected room blocks wrong PIN, allows matching PIN, and blocks strangers", async () => {
  const hostDb = testEnv.authenticatedContext(HOST_UID).firestore();
  const viewerDb = testEnv.authenticatedContext(VIEWER_UID).firestore();
  const strangerDb = testEnv.authenticatedContext(STRANGER_UID).firestore();
  const now = new Date(Date.now() - 5000);
  const pinHash = sha256("4321");

  await assertSucceeds(
    hostDb.collection("rooms").doc("room-pin").set({
      hostUid: HOST_UID,
      viewerUid: "",
      pinHash,
      viewerPinHash: "",
      offerSdp: "",
      answerSdp: "",
      status: "waiting",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Unclaimed viewer cannot read room SDP before joining with valid PIN
  await assertFails(viewerDb.collection("rooms").doc("room-pin").get());
  await assertFails(viewerDb.collection("rooms").get());

  // Wrong PIN fails
  await assertFails(
    viewerDb.collection("rooms").doc("room-pin").update({
      viewerUid: VIEWER_UID,
      viewerPinHash: sha256("0000"),
      status: "joining",
      updatedAt: new Date(Date.now() - 2000),
    })
  );

  // Correct PIN succeeds
  await assertSucceeds(
    viewerDb.collection("rooms").doc("room-pin").update({
      viewerUid: VIEWER_UID,
      viewerPinHash: pinHash,
      status: "joining",
      updatedAt: new Date(Date.now() - 1500),
    })
  );

  // Claimed viewer can now read room and receive offer
  await assertSucceeds(viewerDb.collection("rooms").doc("room-pin").get());

  // Host publishes offer
  await assertSucceeds(
    hostDb.collection("rooms").doc("room-pin").update({
      offerSdp: "v=0\r\no=- 123 2 IN IP4 127.0.0.1\r\n",
      status: "offering",
      updatedAt: new Date(Date.now() - 1200),
    })
  );

  // Viewer writes answer
  await assertSucceeds(
    viewerDb.collection("rooms").doc("room-pin").update({
      answerSdp: "v=0\r\no=- 456 2 IN IP4 127.0.0.1\r\n",
      status: "answering",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Stranger cannot hijack claimed room or read it
  await assertFails(strangerDb.collection("rooms").doc("room-pin").get());
  await assertFails(
    strangerDb.collection("rooms").doc("room-pin").update({
      viewerUid: STRANGER_UID,
      viewerPinHash: pinHash,
      status: "joining",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Same Google account can host and view the same room", async () => {
  const userDb = testEnv.authenticatedContext(HOST_UID).firestore();
  const now = new Date(Date.now() - 4000);

  await assertSucceeds(
    userDb.collection("rooms").doc("self-room").set({
      hostUid: HOST_UID,
      viewerUid: "",
      pinHash: "",
      viewerPinHash: "",
      offerSdp: "",
      answerSdp: "",
      status: "waiting",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    userDb.collection("rooms").doc("self-room").update({
      viewerUid: HOST_UID,
      viewerPinHash: "",
      status: "joining",
      updatedAt: new Date(Date.now() - 2000),
    })
  );
});

test("ICE candidates allow scoped Host/Viewer create & filtered queries and block strangers", async () => {
  const hostDb = testEnv.authenticatedContext(HOST_UID).firestore();
  const viewerDb = testEnv.authenticatedContext(VIEWER_UID).firestore();
  const strangerDb = testEnv.authenticatedContext(STRANGER_UID).firestore();
  const now = new Date(Date.now() - 4000);

  await assertSucceeds(
    hostDb.collection("rooms").doc("ice-room").set({
      hostUid: HOST_UID,
      viewerUid: "",
      pinHash: "",
      viewerPinHash: "",
      offerSdp: "",
      answerSdp: "",
      status: "waiting",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    viewerDb.collection("rooms").doc("ice-room").update({
      viewerUid: VIEWER_UID,
      viewerPinHash: "",
      status: "joining",
      updatedAt: new Date(Date.now() - 3000),
    })
  );

  await assertSucceeds(
    hostDb.collection("rooms").doc("ice-room").collection("candidates").doc("c1").set({
      senderUid: HOST_UID,
      hostUid: HOST_UID,
      viewerUid: VIEWER_UID,
      role: "host",
      sdpMid: "0",
      sdpMLineIndex: 0,
      candidate: "candidate:1 1 udp 2122260223 192.168.1.2 50000 typ host",
      createdAt: new Date(Date.now() - 2000),
    })
  );

  await assertSucceeds(
    viewerDb.collection("rooms").doc("ice-room").collection("candidates").doc("c2").set({
      senderUid: VIEWER_UID,
      hostUid: HOST_UID,
      viewerUid: VIEWER_UID,
      role: "viewer",
      sdpMid: "0",
      sdpMLineIndex: 0,
      candidate: "candidate:2 1 udp 2122260223 192.168.1.3 50001 typ host",
      createdAt: new Date(Date.now() - 1000),
    })
  );

  // Scoped queries matching Kotlin repository
  await assertSucceeds(
    hostDb
      .collection("rooms")
      .doc("ice-room")
      .collection("candidates")
      .where("hostUid", "==", HOST_UID)
      .where("role", "==", "viewer")
      .get()
  );

  await assertSucceeds(
    viewerDb
      .collection("rooms")
      .doc("ice-room")
      .collection("candidates")
      .where("viewerUid", "==", VIEWER_UID)
      .where("role", "==", "host")
      .get()
  );

  // Unfiltered list query fails
  await assertFails(
    strangerDb.collection("rooms").doc("ice-room").collection("candidates").get()
  );

  // Stranger cannot inject candidate
  await assertFails(
    strangerDb.collection("rooms").doc("ice-room").collection("candidates").doc("c3").set({
      senderUid: STRANGER_UID,
      hostUid: HOST_UID,
      viewerUid: VIEWER_UID,
      role: "viewer",
      sdpMid: "0",
      sdpMLineIndex: 0,
      candidate: "candidate:3 1 udp 123 10.0.0.1 1234 typ host",
      createdAt: new Date(Date.now() - 500),
    })
  );
});
