const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_gmail_uid";
const BOB_UID = "bob_gmail_uid";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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

test("Unauthenticated users cannot read or write any JANI AI user data", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const past = new Date(Date.now() - 2000);

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("memories").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_1").set({
      userId: ALICE_UID,
      content: "My favorite color is cyan",
      category: "preference",
      source: "voice",
      createdAt: past,
      updatedAt: past,
    })
  );
});

test("Alice can manage her own profile, memories, messages, and activities", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const updated = new Date(Date.now() - 1000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "alice@gmail.com",
      displayName: "Alice",
      preferredLanguage: "auto",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_1").set({
      userId: ALICE_UID,
      content: "Call Mom every Sunday at 6 PM",
      category: "task",
      source: "voice",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_1").update({
      content: "Call Mom every Sunday at 7 PM",
      updatedAt: updated,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("messages").doc("msg_1").set({
      userId: ALICE_UID,
      role: "user",
      text: "JANI remember my birthday is May 12",
      hasGeneratedImage: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("activities").doc("act_1").set({
      userId: ALICE_UID,
      title: "Voice command received",
      category: "voice",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("memories").get());
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("messages").get());
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("activities").get());
});

test("Cross-Gmail isolation: Bob cannot read or modify Alice's memories or chat history", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("memories").doc("secret_mem").set({
      userId: ALICE_UID,
      content: "Alice private PIN reminder",
      category: "fact",
      source: "chat",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("memories").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("memories").doc("secret_mem").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("messages").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("memories").doc("injected_mem").set({
      userId: ALICE_UID,
      content: "Tampered memory",
      category: "fact",
      source: "chat",
      createdAt: created,
      updatedAt: created,
    })
  );
});

test("Schema validation rejects ghost fields, invalid enums, @DocumentId id field, and future timestamps", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const past = new Date(Date.now() - 5000);
  const future = new Date(Date.now() + 60000);

  // Rejects @DocumentId 'id' inside payload
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_bad_id").set({
      id: "mem_bad_id",
      userId: ALICE_UID,
      content: "Has forbidden id field",
      category: "fact",
      source: "chat",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Rejects invalid category enum
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_bad_cat").set({
      userId: ALICE_UID,
      content: "Bad category",
      category: "hacked",
      source: "chat",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Rejects future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_future").set({
      userId: ALICE_UID,
      content: "Future timestamp",
      category: "fact",
      source: "chat",
      createdAt: future,
      updatedAt: future,
    })
  );
});
