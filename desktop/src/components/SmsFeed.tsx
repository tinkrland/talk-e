import type { SmsEvent } from "../lib/types";

export function SmsFeed({ messages }: { messages: SmsEvent[] }) {
  if (messages.length === 0) {
    return <p className="empty">nothing yet. sms from the talk-e sim shows up here, codes copied straight to the clipboard.</p>;
  }

  return (
    <ul className="sms-feed">
      {messages.map((message, index) => (
        <li key={`${message.at}-${index}`}>
          <div className="sms-head">
            <strong>{message.sender}</strong>
            <span className="muted small">{new Date(message.at).toLocaleTimeString()}</span>
          </div>
          <p>{message.body}</p>
          {message.extractedOtp && (
            <button
              className="otp"
              title="copy again"
              onClick={() => void navigator.clipboard.writeText(message.extractedOtp ?? "")}
            >
              {message.extractedOtp}
            </button>
          )}
        </li>
      ))}
    </ul>
  );
}
