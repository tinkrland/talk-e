# talk-e 

talk-e is a direct-to-consumer hardware and software product that gives founders and remote workers in india and southeast asia a permanent, non-voip western phone number (+1 or +44) inside their existing phone, paired with a desktop companion for instant 2fa and call management.
rather than operating as a telecom carrier or charging recurring software fees, talk-e is built as a high-margin, one-time hardware sale (~75%–85% gross margin) with zero ongoing cloud or telecom infrastructure costs.

## the problem & why existing solutions fail

across india and southeast asia, the overwhelming majority of android smartphones, as well as dual-sim hong kong/china-spec iphones, lack built-in esim chips. at the same time, two rapidly growing groups in these regions urgently need a real western phone number:

- **solo founders & global agencies:** anyone incorporating a us llc or uk ltd needs a +1 or +44 number for stripe, mercury, chase, and irs verification. virtual voip numbers (google voice, skype, openphone) are routinely detected and blocked by banking security systems.
- **remote western job seekers:** talented engineers and operators applying to us/uk remote roles face automatic resume filtering or upfront pay-band anchoring when listing a +91, +63, or +62 number, and need crystal-clear voice calls for live recruiter screens.
until now, their only reliable option was buying a second esim-capable iphone ($400+) just to hold a foreign sim card. talk-e solves this for under $40.

## how talk-e works behind the scenes

talk-e does not manufacture silicon or act as a mobile virtual network operator (mvno). instead, it combines white-labeled industrial smart cards with custom local-first software:

### the hardware 
**euicc nano-sim:** talk-e sources gsma-certified consumer euicc smart cards in bulk from upstream smart-card manufacturers. each card contains an embedded secure element (512kb–1mb flash memory) capable of storing 10 to 15 carrier esim profiles simultaneously. because the chip carries valid gsma root ci certificates and a real 32-digit eid, carriers like tello ($5/mo) or giffgaff treat it identically to a built-in iphone esim.

### the cryptographic handshake 
**ara-m & stk:** standard android phones block third-party apps from writing data to a sim card. before shipping from the factory, talk-e's app signing certificate digest (sha-256 hash) is burned into the card's ara-m (access rule application master) applet, granting the talk-e android app native write access without root. for iphone or multi-device users, the card also includes an on-chip sim toolkit (stk) menu so profiles can be switched from any phone's native settings.

### wi-fi calling & dual-sim backup calling 
once the customer scans their carrier qr code onto the talk-e card, the number registers over vowifi (wi-fi calling). on dual-sim android phones, the talk-e card sits in slot 2 while the user's local sim (jio, airtel, singtel, globe) sits in slot 1—allowing the +1/+44 number to make and receive calls and sms over slot 1's cellular data even when away from home wi-fi.

## the software ecosystem (zero-server architecture):

- **android app:** wraps the open-source lpac local profile assistant engine for unlimited profile downloads and swaps, while adding per-sim gsm mmi/ussd controls (*61*, *62*, **21*) bound strictly to the talk-e subscription id. this lets users configure dedicated voicemail and automated western work-hours call forwarding on phones that normally hide secondary-sim call settings.
- **desktop app (tauri):** serves two purposes without touching a cloud server.
	- via a bundled usb-c ccid smart-card reader, users can load esim profiles straight from windows, macos, or linux (solving ios write restrictions).
	- over an encrypted local wi-fi peer-to-peer bridge (mdns + websocket), incoming +1/+44 sms codes auto-copy to the laptop clipboard and recruiter calls trigger native desktop alerts.
