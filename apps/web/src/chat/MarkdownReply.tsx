import Markdown from 'react-markdown';

/**
 * Renders an assistant reply. Model output is untrusted text (a prompt injection could put anything in it), so
 * only a small whitelist of elements is rendered. No links (phishing), no images (an image URL can leak data to
 * a stranger's server the moment it loads), no raw HTML. Anything else is unwrapped to its plain text.
 */
const ALLOWED = ['p', 'strong', 'em', 'ul', 'ol', 'li', 'code', 'br'];

export function MarkdownReply({ text }: { text: string }) {
  return (
    <Markdown allowedElements={ALLOWED} unwrapDisallowed skipHtml>
      {text}
    </Markdown>
  );
}