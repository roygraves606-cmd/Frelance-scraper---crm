const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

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

test("Unauthenticated user cannot list, read, or write leads", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("leads").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("leads").doc("lead_1").set({
      userId: ALICE_UID,
      name: "Sunrise Bakery",
      status: "new",
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Owner can create, list, partially update status/aiPitch, edit, and delete leads", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const leadRef = aliceDb.collection("users").doc(ALICE_UID).collection("leads").doc("lead_1");

  // Create lead mirroring Kotlin LeadRepository.addLead payload (no @DocumentId `id` field)
  await assertSucceeds(
    leadRef.set({
      userId: ALICE_UID,
      name: "Sunrise Bakery",
      phone: "+1 555 123 4567",
      address: "124 Main St, Austin",
      contact: "Maya Lin",
      email: "maya@sunrisebakery.example",
      serviceOffered: "Website redesign & local SEO",
      status: "new",
      followup: "2026-12-30",
      notes: "Met at counter, interested in new menu site.",
      website: "https://sunrisebakery.example",
      source: "manual",
      rating: "4.8 (124)",
      aiPitch: "",
      createdAt: created,
      updatedAt: created,
    })
  );

  // List query matching Kotlin observeLeads()
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("leads").get()
  );

  // Quick status update matching updateStatus()
  await assertSucceeds(
    leadRef.update({
      status: "approached",
      updatedAt: new Date(Date.now() - 2000),
    })
  );

  // Save Gemini AI pitch matching saveAiPitch()
  await assertSucceeds(
    leadRef.update({
      aiPitch: "Hi Maya, loved Sunrise Bakery! I can help refresh your menu website.",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Full edit matching updateLead()
  await assertSucceeds(
    leadRef.update({
      name: "Sunrise Artisan Bakery",
      phone: "+1 555 123 4567",
      address: "124 Main St, Austin",
      contact: "Maya Lin",
      email: "maya@sunrisebakery.example",
      serviceOffered: "Website redesign + Online ordering",
      status: "accepted",
      followup: "2027-01-05",
      notes: "Sent proposal for $1,800.",
      website: "https://sunrisebakery.example",
      source: "manual",
      rating: "4.8 (124)",
      aiPitch: "Hi Maya, loved Sunrise Bakery!",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  await assertSucceeds(leadRef.delete());
});

test("Rejects @DocumentId `id` key, ghost fields, invalid status, future timestamps, and immutable field tampering", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const leadsCol = aliceDb.collection("users").doc(ALICE_UID).collection("leads");

  // Rejects `id` key inside document payload
  await assertFails(
    leadsCol.doc("lead_bad_id").set({
      id: "lead_bad_id",
      userId: ALICE_UID,
      name: "Bad Lead",
      status: "new",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Rejects ghost field
  await assertFails(
    leadsCol.doc("lead_ghost").set({
      userId: ALICE_UID,
      name: "Ghost Lead",
      status: "new",
      isAdmin: true,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Rejects invalid status enum
  await assertFails(
    leadsCol.doc("lead_bad_status").set({
      userId: ALICE_UID,
      name: "Bad Status",
      status: "UNKNOWN",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Rejects future timestamp
  await assertFails(
    leadsCol.doc("lead_future").set({
      userId: ALICE_UID,
      name: "Future Lead",
      status: "new",
      createdAt: new Date(Date.now() + 60000),
      updatedAt: created,
    })
  );

  // Create valid doc, then verify createdAt & userId immutability on update
  await assertSucceeds(
    leadsCol.doc("lead_valid").set({
      userId: ALICE_UID,
      name: "Valid Studio",
      status: "new",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertFails(
    leadsCol.doc("lead_valid").update({
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertFails(
    leadsCol.doc("lead_valid").update({
      userId: BOB_UID,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Cross-user isolation: Bob cannot read, create, update, or delete Alice's leads", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().collection("users").doc(ALICE_UID).collection("leads").doc("alice_lead").set({
      userId: ALICE_UID,
      name: "Alice Private Lead",
      status: "new",
      createdAt: new Date(Date.now() - 10000),
      updatedAt: new Date(Date.now() - 10000),
    });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const aliceCol = bobDb.collection("users").doc(ALICE_UID).collection("leads");

  await assertFails(aliceCol.get());
  await assertFails(aliceCol.doc("alice_lead").get());
  await assertFails(aliceCol.doc("alice_lead").update({ status: "rejected", updatedAt: new Date(Date.now() - 1000) }));
  await assertFails(aliceCol.doc("alice_lead").delete());
  await assertFails(
    aliceCol.doc("bob_spoof").set({
      userId: BOB_UID,
      name: "Spoof",
      status: "new",
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});
