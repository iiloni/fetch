# 0011: The user's own AI provider

Status: proposed (2027-01-02)

## Context

Fetch is to summarize the page that is open. A model on the phone was tried first (FET-98): Android's own is on few phones, reads only a part of a long page, and its library
reports to Google each time it is used. So the page goes to a provider on the internet, or to a computer of the user's own. A key of Fetch's own would be in an open-source app for anyone to take,
so it is the user's. That makes Fetch keep a secret that costs money, and send away what the user reads. A chat about the page may follow.

## Decisions

**Three interfaces, not a list of companies.** Anthropic's Messages, Google's Gemini and OpenAI's Chat Completions, the last at any address. Many services and programs (OpenRouter,
Ollama, LM Studio) offer that one too, so it covers them without knowing them. OpenAI's newer Responses interface is not used, as few others have it.

**Plain requests, no library.** Each provider has a library, but what Fetch needs of them is one request with a streamed answer and the list of models: three small formats over `HttpURLConnection`, in one file. A
library each would bring megabytes, its own network code and its own rules about retries and logs to check. What a request carries is a list of messages by role, which a chat can use as it is.

**The key belongs to its address.**

- It is encrypted with AES-GCM by a key that Android's keystore holds and never gives out, in a file apart from the settings. Backups leave it out, like everything of Fetch's.
- Provider and address are authenticated with it. So another address makes it useless, even if the file is changed, and Settings drops it and asks again.
- It is in the clear only for one request. A redirect is a failure and is never followed, as it would take the key or the page elsewhere. It is always in a header, never in an address.
- It is never shown, logged or put in an error. `AiException` has room for a code and a status alone, because the platform's own messages can quote a header.
- This does not protect it from someone who controls the phone itself, or from Fetch's own process.

**Nothing leaves without a tap.** A summary starts only from the menu. The first one at each address says what is sent and to whom, and waits. What is sent is the text that the engine finds on the page, at most 50,000 characters, and
not the page's address or title. Private tabs never offer it, and the engine adapter gives no text for them either.

**The page and the answer are both untrusted.** A page can hold text that is meant for the model. It is marked as the page's and cannot end that mark, but no wording makes a model immune. What makes it
safe is that the answer can do nothing: it is shown as plain text, without links, pictures or markup, with the characters taken out that hide or turn round text, and there is nothing to
do with it but copy it. The worst a page can do is to have itself summarized wrongly. A chat with tools would need more than this.

**Errors are Fetch's own words.** What a provider says is looked at for its codes alone. Its text could be anything, such as a request to enter the key somewhere else.

**Plain HTTP for the user's own network alone.** A program such as Ollama has no certificate. Android can allow plain HTTP for single names but not for ranges of addresses, so the app allows it as a whole
(`network_security_config.xml`) and `AiHttp` sets the limit: the address must be written as one in the own network, and of what its name leads to, only an address in that network is connected to. It goes past any proxy. Settings and the first notice say
that others on the network can read it. `isLocalHost` could not decide this alone: it is there to keep pages away from that network, so it takes whatever is odd for local.

**Nothing is stored but the setup.** A summary is in memory while its page stays open, so that opening it again costs nothing. Part of an answer that broke off is not shown as one, as it could lack the point.

## Consequences

- Fetch's other requests (updates, uBlock Origin) are no longer kept from plain HTTP by Android. Each has always insisted on HTTPS in its own code, which now is all there is.
- The formats will change. Each names its documentation's date, and an unknown model still works by typing its name.
- Long pages are cut, and the summary says so. Ollama cuts more, without saying so, where its context is set smaller than the page.
- The provider can keep what it gets, by its own terms. Fetch asks Google and OpenAI not to store the exchange, in the field that each has for it.
- After a loss of Android's keystore key, such as on some resets, the key has to be entered again. Fetch says so.
